package io.aevumpay.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class AgentRateLimiterTest {

    static final class MutableClock extends Clock {
        long ms = 1_800_000_000_000L;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(ms); }
        @Override public long millis() { return ms; }
    }

    final MutableClock clock = new MutableClock();
    final AgentProperties props = new AgentProperties();
    final AgentRateLimiter limiter = new AgentRateLimiter(props, clock);

    @Test
    void perIpRunLimit_blocksAfterLimitAndResetsAfterWindow() {
        for (int i = 0; i < 20; i++) assertNull(limiter.checkRunIp("1.1.1.1"), "request " + i);
        AgentRateLimiter.Refusal r = limiter.checkRunIp("1.1.1.1");
        assertNotNull(r);
        assertEquals("rate_limited", r.code());
        assertTrue(r.retryAfterSeconds() > 0 && r.retryAfterSeconds() <= 60);
        assertNull(limiter.checkRunIp("2.2.2.2"), "other IP has its own bucket");
        assertNull(limiter.checkReadIp("1.1.1.1"), "read endpoints have a separate bucket");
        clock.ms += 60_000;
        assertNull(limiter.checkRunIp("1.1.1.1"), "window slid");
    }

    @Test
    void perVaultSendLimit_andRelease() {
        for (int i = 0; i < 10; i++) assertNull(limiter.reserveSend("0xvault").refusal());
        AgentRateLimiter.SendCheck c = limiter.reserveSend("0xvault");
        assertNotNull(c.refusal());
        assertEquals("rate_limited_vault", c.refusal().code());
        assertNull(limiter.reserveSend("0xother").refusal(), "another vault is unaffected");
    }

    @Test
    void releasedReservation_doesNotCount() {
        AgentRateLimiter.SendReservation first = null;
        for (int i = 0; i < 10; i++) {
            var c = limiter.reserveSend("0xv");
            if (i == 0) first = c.reservation();
        }
        limiter.releaseSend(first);
        limiter.releaseSend(first); // idempotent
        assertNull(limiter.reserveSend("0xv").refusal());
        assertNotNull(limiter.reserveSend("0xv").refusal());
    }

    @Test
    void globalSendLimit_acrossVaults() {
        props.setVaultSendsPerHour(0); // disable per-vault to isolate the global limit
        for (int i = 0; i < 60; i++) assertNull(limiter.reserveSend("0xv" + i).refusal());
        AgentRateLimiter.SendCheck c = limiter.reserveSend("0xnew");
        assertNotNull(c.refusal());
        assertEquals("rate_limited_global", c.refusal().code());
        clock.ms += AgentRateLimiter.HOUR_MS;
        assertNull(limiter.reserveSend("0xnew").refusal());
    }

    @Test
    void gasFloor() {
        BigInteger wei = BigInteger.TEN.pow(18);
        assertNull(limiter.checkGasFloor(wei.multiply(BigInteger.valueOf(5)).divide(BigInteger.valueOf(1000))), "0.005 == floor passes");
        AgentRateLimiter.Refusal r = limiter.checkGasFloor(wei.divide(BigInteger.valueOf(1000)));
        assertNotNull(r);
        assertEquals("agent_gas_low", r.code());
        assertTrue(r.message().contains("0.001 tQDAY"));
        assertNull(limiter.checkGasFloor(null), "unknown balance does not block");
        props.setMinAgentGasBalance(BigDecimal.ZERO);
        assertNull(limiter.checkGasFloor(BigInteger.ZERO), "0 disables the floor");
    }

    @Test
    void disabled_neverRefuses() {
        props.setRateLimitEnabled(false);
        for (int i = 0; i < 500; i++) {
            assertNull(limiter.checkRunIp("9.9.9.9"));
            assertNull(limiter.reserveSend("0xv").refusal());
        }
        assertNull(limiter.checkGasFloor(BigInteger.ZERO));
    }
}
