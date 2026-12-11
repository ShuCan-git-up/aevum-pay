package io.aevumpay.agent;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Off-chain mirror of AgentVault.agentPay's checks, so a refusal is explained before any gas is spent.
 * The contract re-checks everything; this is for a clear answer, not for security.
 */
public final class PolicyChecker {

    public static final int PENDING = 1;
    public static final int PARTIALLY_PAID = 2;
    private static final String[] STATUS = {"None", "Pending", "PartiallyPaid", "Paid", "Cancelled", "Refunded", "Expired"};
    public static final String ZERO = "0x0000000000000000000000000000000000000000";

    private PolicyChecker() {}

    public record VaultState(
            String vault,
            String owner,
            boolean paused,
            BigInteger balance,
            String agent,
            boolean agentActive,
            boolean allowAllMerchants,
            long expiresAt,
            BigInteger maxPerPayment,
            BigInteger dailyCap,
            BigInteger spentToday) {

        public BigInteger remainingToday() {
            BigInteger left = dailyCap.subtract(spentToday);
            return left.signum() < 0 ? BigInteger.ZERO : left;
        }
    }

    public record InvoiceFacts(
            long id, String merchant, int status, String payer, BigInteger amount, BigInteger paid, boolean allowPartial) {

        public BigInteger remaining() {
            return amount.subtract(paid).max(BigInteger.ZERO);
        }
    }

    public record Check(String rule, boolean ok, String detail) {}

    public static List<Check> check(
            VaultState v, InvoiceFacts inv, boolean merchantAllowed, BigInteger amount, BigInteger instructionMax, long now) {
        List<Check> out = new ArrayList<>();
        out.add(new Check("vault not paused", !v.paused(), v.paused() ? "The owner has paused this vault" : "Active"));
        out.add(new Check("agent key authorized", v.agentActive(),
                v.agentActive() ? "Key " + v.agent() + " is active" : "This agent key is not authorized or was revoked"));
        boolean live = now <= v.expiresAt();
        out.add(new Check("agent key not expired", live,
                (live ? "Valid until " : "Expired at ") + java.time.Instant.ofEpochSecond(v.expiresAt())));
        if (instructionMax != null) {
            boolean ok = amount.compareTo(instructionMax) <= 0;
            out.add(new Check("within your instruction", ok,
                    fmt(amount) + (ok ? " ≤ " : " > ") + fmt(instructionMax) + " tUSD8 you allowed"));
        }
        boolean perOk = amount.compareTo(v.maxPerPayment()) <= 0;
        out.add(new Check("per-payment cap", perOk,
                fmt(amount) + (perOk ? " ≤ " : " > ") + "cap " + fmt(v.maxPerPayment()) + " tUSD8"));
        BigInteger left = v.remainingToday();
        boolean dayOk = amount.compareTo(left) <= 0;
        out.add(new Check("daily cap", dayOk,
                "Spent today " + fmt(v.spentToday()) + " / " + fmt(v.dailyCap()) + "; this payment " + fmt(amount)
                        + (dayOk ? " fits" : " exceeds the " + fmt(left) + " left today")));
        boolean mOk = v.allowAllMerchants() || merchantAllowed;
        out.add(new Check("merchant allowlisted", mOk,
                v.allowAllMerchants() ? "All merchants allowed" : (mOk ? inv.merchant() + " is on the allowlist" : inv.merchant() + " is not on the allowlist")));
        boolean payable = inv.status() == PENDING || inv.status() == PARTIALLY_PAID;
        out.add(new Check("invoice payable", payable, "Invoice #" + inv.id() + " is " + statusName(inv.status())));
        boolean payerOk = inv.payer() == null || inv.payer().equalsIgnoreCase(ZERO) || inv.payer().equalsIgnoreCase(v.vault());
        out.add(new Check("vault may pay this invoice", payerOk,
                payerOk ? (inv.payer() == null || inv.payer().equalsIgnoreCase(ZERO) ? "Open invoice" : "Invoice names this vault as payer")
                        : "Invoice is locked to payer " + inv.payer()));
        boolean amtOk = amount.signum() > 0 && amount.compareTo(inv.remaining()) <= 0
                && (inv.allowPartial() || amount.equals(inv.remaining()));
        out.add(new Check("amount matches invoice", amtOk, "Paying " + fmt(amount) + " of " + fmt(inv.remaining()) + " remaining"));
        boolean balOk = amount.compareTo(v.balance()) <= 0;
        out.add(new Check("vault balance", balOk, "Vault holds " + fmt(v.balance()) + " tUSD8"));
        return out;
    }

    public static String statusName(int s) {
        return s >= 0 && s < STATUS.length ? STATUS[s] : "Unknown(" + s + ")";
    }

    public static String fmt(BigInteger base) {
        if (base == null) return "—";
        return new BigDecimal(base).movePointLeft(6).stripTrailingZeros().toPlainString();
    }

    public static BigInteger toBase(BigDecimal human) {
        return human == null ? null : human.movePointRight(6).setScale(0, java.math.RoundingMode.DOWN).toBigIntegerExact();
    }
}
