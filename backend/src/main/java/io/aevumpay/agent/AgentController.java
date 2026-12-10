package io.aevumpay.agent;

import io.aevumpay.common.ApiException;
import io.aevumpay.config.AevumProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AgentController {

    private final AgentProperties props;
    private final AevumProperties chain;
    private final AgentService agent;
    private final VaultChain vaults;
    private final AgentPaymentRepository payments;
    private final AgentVaultRepository created;
    private final AgentRateLimiter limiter;

    public AgentController(AgentProperties props, AevumProperties chain, AgentService agent, VaultChain vaults,
            AgentPaymentRepository payments, AgentVaultRepository created, AgentRateLimiter limiter) {
        this.limiter = limiter;
        this.created = created;
        this.props = props;
        this.chain = chain;
        this.agent = agent;
        this.vaults = vaults;
        this.payments = payments;
    }

    @GetMapping("/api/v1/public/agent/config")
    public Map<String, Object> config() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("vaultAddress", props.getVaultAddress());
        m.put("factoryAddress", props.getFactoryAddress());
        m.put("agentAddress", vaults.agentAddress() == null ? "" : vaults.agentAddress());
        m.put("parser", agent.parserMode());
        m.put("canSend", vaults.canSend());
        m.put("authMaxAgeSeconds", props.getAuthMaxAgeSeconds());
        m.put("explorerUrl", chain.getExplorerUrl());
        m.put("vaultsCreated", created.count());
        return m;
    }

    @GetMapping("/api/v1/public/agent/auth-message")
    public Map<String, Object> authMessage(@RequestParam String vault) {
        long now = System.currentTimeMillis() / 1000;
        return Map.of("message", OwnerAuth.message(addr(vault), now));
    }

    @GetMapping("/api/v1/public/agent/vault")
    public Map<String, Object> vault(@RequestParam String address) {
        String v = addr(address);
        try {
            var s = vaults.state(v);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("vault", v);
            m.put("owner", s.owner());
            m.put("paused", s.paused());
            m.put("balance", s.balance().toString());
            m.put("agent", s.agent());
            m.put("agentActive", s.agentActive());
            m.put("allowAllMerchants", s.allowAllMerchants());
            m.put("expiresAt", s.expiresAt());
            m.put("maxPerPayment", s.maxPerPayment().toString());
            m.put("dailyCap", s.dailyCap().toString());
            m.put("spentToday", s.spentToday().toString());
            m.put("remainingToday", s.remainingToday().toString());
            return m;
        } catch (Exception e) {
            throw ApiException.badRequest("not_a_vault", "Could not read vault " + v + ": " + e.getMessage());
        }
    }

    /** Vaults owned by `owner`: factory-created ones (indexed VaultCreated) plus the demo vault if it is theirs. */
    @GetMapping("/api/v1/public/agent/vaults")
    public List<Map<String, Object>> vaults(@RequestParam String owner) {
        String o = addr(owner);
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (AgentVaultEntity e : created.findByOwnerOrderByBlockNumberDesc(o)) {
            out.add(Map.of("vault", e.getVault(), "source", "factory", "txHash", e.getTxHash(), "blockNumber", e.getBlockNumber()));
        }
        String demo = props.getVaultAddress();
        if (!demo.isBlank()) {
            try {
                if (vaults.owner(demo).equalsIgnoreCase(o)) out.add(Map.of("vault", demo.toLowerCase(Locale.ROOT), "source", "demo"));
            } catch (Exception ignored) {
                // demo vault unreadable; skip
            }
        }
        return out;
    }

    @GetMapping("/api/v1/public/agent/payments")
    public List<Map<String, Object>> payments(@RequestParam String vault) {
        return payments.findTop50ByVaultOrderByBlockNumberDescLogIndexDesc(addr(vault)).stream().map(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("invoiceId", p.getChainInvoiceId());
            m.put("merchant", p.getMerchant());
            m.put("agent", p.getAgent());
            m.put("amount", p.getAmount().toString());
            m.put("memoHash", p.getMemoHash());
            m.put("txHash", p.getTxHash());
            m.put("blockNumber", p.getBlockNumber());
            return m;
        }).toList();
    }

    public record RunRequest(String instruction, String vault, Boolean dryRun, String authMessage, String authSignature) {}

    @PostMapping("/api/v1/public/agent/run")
    public AgentService.RunResult run(@RequestBody RunRequest req) {
        String v = addr(req.vault() == null || req.vault().isBlank() ? props.getVaultAddress() : req.vault());
        boolean dry = Boolean.TRUE.equals(req.dryRun());
        if (!dry) {
            String signer;
            try {
                signer = OwnerAuth.verify(req.authMessage(), req.authSignature(), v, System.currentTimeMillis() / 1000, props.getAuthMaxAgeSeconds());
            } catch (IllegalArgumentException e) {
                throw ApiException.unauthorized("Owner authorization required: " + e.getMessage());
            }
            String owner;
            try {
                owner = vaults.owner(v);
            } catch (Exception e) {
                throw ApiException.badRequest("not_a_vault", "Could not read vault owner");
            }
            if (!owner.equalsIgnoreCase(signer)) {
                throw ApiException.unauthorized("Only the vault owner " + owner + " can instruct this agent (signed by " + signer + ")");
            }
        }
        AgentRateLimiter.SendReservation reservation = null;
        if (!dry) {
            AgentRateLimiter.SendCheck c = limiter.reserveSend(v);
            if (c.refusal() != null) throw tooMany(c.refusal());
            reservation = c.reservation();
            AgentRateLimiter.Refusal lowGas = gasFloor();
            if (lowGas != null) {
                limiter.releaseSend(reservation);
                throw tooMany(lowGas);
            }
        }
        AgentService.RunResult result;
        try {
            result = agent.run(req.instruction(), v, dry);
        } catch (RuntimeException e) {
            limiter.releaseSend(reservation);
            throw e;
        }
        // Only a transaction that was actually sent keeps its slot in the per-vault / global hourly windows.
        if (result.txHash() == null) limiter.releaseSend(reservation);
        return result;
    }

    private AgentRateLimiter.Refusal gasFloor() {
        if (!vaults.canSend()) return null; // sending is disabled anyway; AgentService reports it
        try {
            return limiter.checkGasFloor(vaults.agentNativeBalance());
        } catch (Exception e) {
            return null; // RPC hiccup: do not block; the send itself will fail clearly if gas is missing
        }
    }

    private static RateLimitedException tooMany(AgentRateLimiter.Refusal r) {
        return new RateLimitedException(r.code(), r.message(), r.retryAfterSeconds());
    }

    private static String addr(String a) {
        if (a == null || !a.trim().matches("0x[0-9a-fA-F]{40}")) {
            throw ApiException.badRequest("bad_address", "Expected a 0x address");
        }
        return a.trim().toLowerCase(Locale.ROOT);
    }
}
