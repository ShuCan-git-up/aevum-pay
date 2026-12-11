package io.aevumpay.agent;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * In-memory gas/LLM abuse protection for the agent API. Sliding windows:
 * <ul>
 *   <li>per client IP, POST /agent/run (the LLM parse): default 20 / minute</li>
 *   <li>per client IP, read-only agent endpoints (polled by the /agent page): default 120 / minute</li>
 *   <li>per vault, real agentPay sends: default 10 / hour</li>
 *   <li>global, real agentPay sends from the shared agent key: default 60 / hour</li>
 * </ul>
 * plus a gas floor on the agent key's native tQDAY balance for real sends.
 * A limit of 0 disables that check. Counters are per process and reset on restart.
 */
@Component
public class AgentRateLimiter {

    public static final long MINUTE_MS = 60_000L;
    public static final long HOUR_MS = 3_600_000L;
    private static final BigInteger WEI = BigInteger.TEN.pow(18);

    public record Refusal(String code, String message, long retryAfterSeconds) {}

    private final AgentProperties props;
    private final Clock clock;
    private final Map<String, Deque<Slot>> windows = new ConcurrentHashMap<>();

    /** One counted event. A send reservation keeps references to its slots so it can release exactly its own. */
    private static final class Slot {
        final long at;
        Slot(long at) { this.at = at; }
    }

    /** Handle for a reserved real agentPay send. */
    public static final class SendReservation {
        private final String vaultKey;
        private final Slot vaultSlot;
        private final Slot globalSlot;
        private boolean released;

        private SendReservation(String vaultKey, Slot vaultSlot, Slot globalSlot) {
            this.vaultKey = vaultKey;
            this.vaultSlot = vaultSlot;
            this.globalSlot = globalSlot;
        }
    }

    public record SendCheck(Refusal refusal, SendReservation reservation) {}

    @Autowired
    public AgentRateLimiter(AgentProperties props) {
        this(props, Clock.systemUTC());
    }

    AgentRateLimiter(AgentProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
    }

    /** Per-IP check for POST /agent/run. Returns null when allowed. */
    public Refusal checkRunIp(String ip) {
        return hit("run:" + ip, props.getIpRunPerMinute(), MINUTE_MS,
                "Too many agent requests from your network (" + props.getIpRunPerMinute() + " per minute).");
    }

    /** Per-IP check for read-only agent endpoints. Returns null when allowed. */
    public Refusal checkReadIp(String ip) {
        return hit("read:" + ip, props.getIpReadPerMinute(), MINUTE_MS,
                "Too many agent requests from your network (" + props.getIpReadPerMinute() + " per minute).");
    }

    /**
     * Reserves one real agentPay send for this vault (per-vault and global windows), before any LLM call or transaction.
     * The reservation is released if no transaction is sent afterwards.
     */
    public synchronized SendCheck reserveSend(String vault) {
        if (!props.isRateLimitEnabled()) return new SendCheck(null, null);
        long now = clock.millis();
        String vKey = "vault:" + vault.toLowerCase();
        int perVault = props.getVaultSendsPerHour();
        int global = props.getGlobalSendsPerHour();
        if (perVault > 0 && count(vKey, now, HOUR_MS) >= perVault) {
            return new SendCheck(new Refusal("rate_limited_vault",
                    "This vault reached its agent payment limit (" + perVault + " per hour). No transaction was sent. Please try again later.",
                    retryAfter(vKey, now, HOUR_MS)), null);
        }
        if (global > 0 && count("global", now, HOUR_MS) >= global) {
            return new SendCheck(new Refusal("rate_limited_global",
                    "The shared agent key reached its payment limit (" + global + " per hour). No transaction was sent. Please try again later.",
                    retryAfter("global", now, HOUR_MS)), null);
        }
        return new SendCheck(null, new SendReservation(vKey, add(vKey, now), add("global", now)));
    }

    /** Gives back a reservation when the run ended without sending a transaction (e.g. refused by policy). */
    public synchronized void releaseSend(SendReservation r) {
        if (r == null || r.released) return;
        r.released = true;
        Deque<Slot> v = windows.get(r.vaultKey);
        if (v != null) v.remove(r.vaultSlot);
        Deque<Slot> g = windows.get("global");
        if (g != null) g.remove(r.globalSlot);
    }

    /** Gas floor: returns a refusal when the agent key holds less native tQDAY than the configured minimum. */
    public Refusal checkGasFloor(BigInteger balanceWei) {
        BigDecimal min = props.getMinAgentGasBalance();
        if (!props.isRateLimitEnabled() || min == null || min.signum() <= 0 || balanceWei == null) return null;
        BigInteger floor = min.multiply(new BigDecimal(WEI)).toBigInteger();
        if (balanceWei.compareTo(floor) >= 0) return null;
        String have = new BigDecimal(balanceWei).divide(new BigDecimal(WEI)).stripTrailingZeros().toPlainString();
        return new Refusal("agent_gas_low",
                "The agent key's gas balance is too low (" + have + " tQDAY, minimum " + min.stripTrailingZeros().toPlainString()
                        + " tQDAY). No transaction was sent; the operator needs to top up the agent key.", 0);
    }

    private synchronized Refusal hit(String key, int limit, long windowMs, String what) {
        if (!props.isRateLimitEnabled() || limit <= 0) return null;
        long now = clock.millis();
        if (count(key, now, windowMs) >= limit) {
            long retry = retryAfter(key, now, windowMs);
            return new Refusal("rate_limited", what + " No AI call was made. Please retry in " + retry + " s.", retry);
        }
        add(key, now);
        return null;
    }

    private int count(String key, long now, long windowMs) {
        Deque<Slot> q = windows.get(key);
        if (q == null) return 0;
        while (!q.isEmpty() && now - q.peekFirst().at >= windowMs) q.pollFirst();
        // bound memory: drop idle per-IP windows
        if (q.isEmpty() && windows.size() > 10_000) windows.remove(key);
        return q.size();
    }

    private Slot add(String key, long now) {
        Slot s = new Slot(now);
        windows.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(s);
        return s;
    }

    private long retryAfter(String key, long now, long windowMs) {
        Deque<Slot> q = windows.get(key);
        if (q == null || q.isEmpty()) return 1;
        return Math.max(1, (q.peekFirst().at + windowMs - now + 999) / 1000);
    }
}
