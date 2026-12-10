package io.aevumpay.agent;

import io.aevumpay.chain.InvoiceReader;
import io.aevumpay.chain.OnChainInvoice;
import io.aevumpay.common.ApiException;
import io.aevumpay.config.AevumProperties;
import io.aevumpay.invoice.InvoiceEntity;
import io.aevumpay.invoice.InvoiceRepository;
import io.aevumpay.invoice.InvoiceStatus;
import io.aevumpay.merchant.MerchantEntity;
import io.aevumpay.merchant.MerchantRepository;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * instruction → parsed intent → candidate invoices → policy check → on-chain simulation → agentPay → confirmed.
 * Every step is returned so the UI can show exactly what the agent did and why.
 */
@Service
public class AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);

    public record Step(String key, String title, String status, String detail, Object data) {}

    public record RunResult(String outcome, String summary, Intent intent, Long invoiceId, String txHash,
            String explorerUrl, List<Step> steps) {}

    private final AgentProperties props;
    private final AevumProperties chain;
    private final LlmIntentParser llm;
    private final VaultChain vaults;
    private final InvoiceRepository invoices;
    private final MerchantRepository merchants;
    private final InvoiceReader reader;

    public AgentService(AgentProperties props, AevumProperties chain, LlmIntentParser llm, VaultChain vaults,
            InvoiceRepository invoices, MerchantRepository merchants, InvoiceReader reader) {
        this.props = props;
        this.chain = chain;
        this.llm = llm;
        this.vaults = vaults;
        this.invoices = invoices;
        this.merchants = merchants;
        this.reader = reader;
    }

    public String parserMode() {
        return props.aiConfigured() ? "llm:" + props.getAiModel() : "rules";
    }

    public Intent parse(String instruction, List<String> names, List<Step> steps) {
        LlmIntentParser.Result r = llm.parse(instruction, names);
        Intent rules = RuleIntentParser.parse(instruction, names);
        Intent intent;
        if (r.intent() != null && !r.intent().empty()) {
            intent = r.intent();
        } else {
            String why = r.error() != null ? r.error() : "LLM returned no usable intent";
            intent = rules.withParser("rules", "Fallback: " + why);
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("parser", intent.parser());
        d.put("merchant", intent.merchant());
        d.put("maxAmount", intent.maxAmount() == null ? null : intent.maxAmount().toPlainString());
        d.put("invoiceId", intent.invoiceId());
        d.put("orderId", intent.orderId());
        if (intent.note() != null) d.put("note", intent.note());
        String label = intent.parser().startsWith("llm") ? "LLM (" + props.getAiModel() + ")" : "rule-based parser";
        steps.add(new Step("intent", "Parsed intent", intent.empty() ? "fail" : "ok",
                "Read by the " + label + ": merchant=" + nz(intent.merchant()) + ", max=" + (intent.maxAmount() == null ? "—" : intent.maxAmount().toPlainString() + " tUSD8")
                        + ", invoice=" + (intent.invoiceId() == null ? "—" : "#" + intent.invoiceId()) + ", order=" + nz(intent.orderId()), d));
        return intent;
    }

    public RunResult run(String instruction, String vault, boolean dryRun) {
        List<Step> steps = new ArrayList<>();
        if (instruction == null || instruction.isBlank()) throw ApiException.badRequest("instruction_required", "Type an instruction");
        if (instruction.length() > 500) throw ApiException.badRequest("instruction_too_long", "Keep it under 500 characters");
        List<MerchantEntity> all = merchants.findAll();
        List<String> names = all.stream().map(MerchantEntity::getName).filter(n -> n != null && !n.isBlank()).toList();
        Intent intent = parse(instruction, names, steps);
        if (intent.empty()) {
            return done("refused", "I could not tell which invoice to pay. Name a merchant, an invoice # or an order ID.", intent, null, null, steps);
        }

        // ---- resolve merchant
        String merchantAddr = null;
        if (intent.merchant() != null) {
            String m = intent.merchant().trim().toLowerCase(Locale.ROOT);
            if (m.matches("0x[0-9a-f]{40}")) {
                merchantAddr = m;
            } else {
                MerchantEntity hit = all.stream().filter(e -> e.getName() != null && e.getName().equalsIgnoreCase(m)).findFirst()
                        .or(() -> all.stream().filter(e -> e.getName() != null && (e.getName().toLowerCase(Locale.ROOT).contains(m) || m.contains(e.getName().toLowerCase(Locale.ROOT)))).findFirst())
                        .orElse(null);
                if (hit != null) merchantAddr = hit.getWalletAddress().toLowerCase(Locale.ROOT);
                else if (intent.invoiceId() == null && intent.orderId() == null) {
                    steps.add(new Step("candidates", "Find invoices", "fail", "No merchant called \"" + intent.merchant() + "\". Known: " + String.join(", ", names), null));
                    return done("refused", "Unknown merchant \"" + intent.merchant() + "\".", intent, null, null, steps);
                }
            }
        }

        // ---- candidates
        String v = vault.toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        final String mAddr = merchantAddr;
        List<InvoiceEntity> open = invoices.findWithMerchantByStatusIn(List.of(InvoiceStatus.CREATING, InvoiceStatus.PENDING, InvoiceStatus.PARTIALLY_PAID)).stream()
                .filter(i -> i.getChainInvoiceId() != null)
                .filter(i -> intent.invoiceId() == null || intent.invoiceId().equals(i.getChainInvoiceId()))
                .filter(i -> mAddr == null || i.getMerchant().getWalletAddress().equalsIgnoreCase(mAddr))
                .filter(i -> intent.orderId() == null || intent.orderId().equalsIgnoreCase(i.getOrderId()))
                .sorted(Comparator.comparing(InvoiceEntity::getChainInvoiceId))
                .toList();
        List<Map<String, Object>> listed = new ArrayList<>();
        InvoiceEntity pick = null;
        String skipReason = null;
        BigInteger max = PolicyChecker.toBase(intent.maxAmount());
        for (InvoiceEntity i : open) {
            Map<String, Object> row = new LinkedHashMap<>();
            BigInteger remaining = i.getAmount().subtract(i.getPaidAmount());
            row.put("invoiceId", i.getChainInvoiceId());
            row.put("merchant", i.getMerchant().getName());
            row.put("remaining", PolicyChecker.fmt(remaining));
            row.put("payer", i.getPayerAddress() == null || i.getPayerAddress().isBlank() ? "open" : i.getPayerAddress());
            String why = null;
            if (i.getDueAt() != null && i.getDueAt().isBefore(now)) why = "expired";
            else if (i.getPayerAddress() != null && !i.getPayerAddress().isBlank() && !PolicyChecker.ZERO.equalsIgnoreCase(i.getPayerAddress())
                    && !i.getPayerAddress().equalsIgnoreCase(v)) why = "locked to another payer";
            row.put("eligible", why == null);
            if (why != null) row.put("skip", why);
            listed.add(row);
            boolean fits = max == null || remaining.compareTo(max) <= 0;
            if (why == null && (pick == null || (fits && max != null && pick.getAmount().subtract(pick.getPaidAmount()).compareTo(max) > 0))) {
                pick = i; // first eligible invoice, preferring one that fits the instruction's max
            } else if (why != null && skipReason == null) {
                skipReason = "#" + i.getChainInvoiceId() + " " + why;
            }
        }
        if (pick == null) {
            String detail = open.isEmpty() ? "No open invoices match" + (mAddr == null ? "" : " merchant " + mAddr)
                    : "None of the matching invoices can be paid by this vault (" + skipReason + ")";
            steps.add(new Step("candidates", "Find invoices", "fail", detail, listed));
            return done("refused", detail + ".", intent, null, null, steps);
        }
        steps.add(new Step("candidates", "Find invoices", "ok", listed.size() + " match; picked invoice #" + pick.getChainInvoiceId()
                + " (" + PolicyChecker.fmt(pick.getAmount().subtract(pick.getPaidAmount())) + " tUSD8 left)", listed));
        long id = pick.getChainInvoiceId();

        // ---- policy (fresh on-chain reads)
        PolicyChecker.VaultState state;
        OnChainInvoice inv;
        boolean allowed;
        try {
            state = vaults.state(v);
            inv = reader.read(id);
            allowed = vaults.merchantAllowed(v, inv.merchant());
        } catch (Exception e) {
            steps.add(new Step("policy", "Policy check", "fail", "Could not read the vault or invoice: " + e.getMessage(), null));
            return done("error", "Chain read failed.", intent, id, null, steps);
        }
        BigInteger remaining = inv.amount().subtract(inv.paidAmount());
        BigInteger amount = remaining;
        if (max != null && remaining.compareTo(max) > 0 && inv.allowPartial()) amount = max;
        var facts = new PolicyChecker.InvoiceFacts(id, inv.merchant(), inv.status(), inv.payer(), inv.amount(), inv.paidAmount(), inv.allowPartial());
        var checks = PolicyChecker.check(state, facts, allowed, amount, max, now.getEpochSecond());
        var failed = checks.stream().filter(c -> !c.ok()).toList();
        steps.add(new Step("policy", "Policy check (off-chain)", failed.isEmpty() ? "ok" : "fail",
                failed.isEmpty() ? "All " + checks.size() + " rules pass for " + PolicyChecker.fmt(amount) + " tUSD8"
                        : "Refused: " + failed.get(0).detail(), checks));
        if (!failed.isEmpty()) {
            return done("refused", "Refused — " + failed.get(0).rule() + ": " + failed.get(0).detail(), intent, id, null, steps);
        }

        // ---- simulate on-chain (the contract is the real gatekeeper)
        byte[] memo = VaultChain.memo(instruction);
        try {
            String err = vaults.simulate(v, id, amount, memo);
            if (err != null) {
                steps.add(new Step("simulate", "On-chain simulation", "fail", "AgentVault would revert: " + err, null));
                return done("refused", "Refused by the contract: " + err, intent, id, null, steps);
            }
            steps.add(new Step("simulate", "On-chain simulation", "ok", "eth_call agentPay(" + id + ", " + amount + ") succeeds", null));
        } catch (Exception e) {
            steps.add(new Step("simulate", "On-chain simulation", "fail", e.getMessage(), null));
            return done("error", "Simulation failed.", intent, id, null, steps);
        }
        if (dryRun) {
            return done("planned", "Dry run: would pay invoice #" + id + " " + PolicyChecker.fmt(amount) + " tUSD8.", intent, id, null, steps);
        }

        // ---- send
        String hash;
        try {
            hash = vaults.agentPay(v, id, amount, memo).txHash();
            steps.add(new Step("submitted", "Signed with the agent key", "ok", "agentPay sent from " + vaults.agentAddress(), txData(hash, null)));
        } catch (Exception e) {
            log.warn("agentPay send failed: {}", e.toString());
            steps.add(new Step("submitted", "Send transaction", "fail", String.valueOf(e.getMessage()), null));
            return done("error", "Sending failed.", intent, id, null, steps);
        }
        try {
            var r = vaults.waitFor(hash);
            steps.add(new Step("confirmed", "Confirmed on Aevum", r.success() ? "ok" : "fail",
                    (r.success() ? "Included in block " : "Reverted in block ") + r.blockNumber() + " · gas " + r.gasUsed(),
                    txData(hash, r.blockNumber())));
            if (!r.success()) return done("error", "Transaction reverted.", intent, id, hash, steps);
        } catch (Exception e) {
            steps.add(new Step("confirmed", "Waiting for confirmation", "info", "Not confirmed yet: " + e.getMessage(), txData(hash, null)));
            return done("submitted", "Sent; confirmation pending.", intent, id, hash, steps);
        }
        return done("paid", "Paid invoice #" + id + ": " + PolicyChecker.fmt(amount) + " tUSD8 to " + inv.merchant() + ".", intent, id, hash, steps);
    }

    private RunResult done(String outcome, String summary, Intent intent, Long id, String hash, List<Step> steps) {
        return new RunResult(outcome, summary, intent, id, hash, hash == null ? null : explorer(hash), steps);
    }

    String explorer(String hash) {
        String base = chain.getExplorerUrl() == null ? "" : chain.getExplorerUrl().replaceAll("/+$", "");
        return base.isEmpty() ? null : base + "/tx/" + hash;
    }

    private Map<String, Object> txData(String hash, Long block) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("txHash", hash);
        if (block != null) m.put("blockNumber", block);
        m.put("explorerUrl", explorer(hash));
        return m;
    }

    private static String nz(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }
}
