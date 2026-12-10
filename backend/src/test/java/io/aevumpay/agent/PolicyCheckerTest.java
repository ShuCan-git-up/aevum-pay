package io.aevumpay.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;

class PolicyCheckerTest {

    static final String VAULT = "0x00000000000000000000000000000000000000aa";
    static final String M = "0x00000000000000000000000000000000000000bb";
    static final long NOW = 1_800_000_000L;

    static BigInteger u(long human) {
        return BigInteger.valueOf(human).multiply(BigInteger.valueOf(1_000_000));
    }

    static PolicyChecker.VaultState vault(boolean paused, boolean active, long exp, long spent) {
        return new PolicyChecker.VaultState(VAULT, "0xowner", paused, u(100), "0xagent", active, false, exp, u(20), u(50), u(spent));
    }

    static PolicyChecker.InvoiceFacts inv(long amount, int status, String payer) {
        return new PolicyChecker.InvoiceFacts(7, M, status, payer, u(amount), BigInteger.ZERO, false);
    }

    static List<String> failed(List<PolicyChecker.Check> c) {
        return c.stream().filter(x -> !x.ok()).map(PolicyChecker.Check::rule).toList();
    }

    @Test
    void allPass() {
        var c = PolicyChecker.check(vault(false, true, NOW + 100, 0), inv(15, 1, VAULT), true, u(15), u(50), NOW);
        assertTrue(failed(c).isEmpty(), failed(c).toString());
    }

    @Test
    void overPerPaymentCap() {
        var c = PolicyChecker.check(vault(false, true, NOW + 100, 0), inv(25, 1, null), true, u(25), null, NOW);
        assertEquals(List.of("per-payment cap"), failed(c));
    }

    @Test
    void overDailyCap_and_overInstruction() {
        var c = PolicyChecker.check(vault(false, true, NOW + 100, 40), inv(15, 1, null), true, u(15), u(10), NOW);
        assertEquals(List.of("within your instruction", "daily cap"), failed(c));
    }

    @Test
    void merchantNotAllowed_paused_expired_revoked() {
        var c = PolicyChecker.check(vault(true, false, NOW - 1, 0), inv(5, 1, null), false, u(5), null, NOW);
        assertEquals(List.of("vault not paused", "agent key authorized", "agent key not expired", "merchant allowlisted"), failed(c));
    }

    @Test
    void invoiceNotPayable_otherPayer() {
        var c = PolicyChecker.check(vault(false, true, NOW + 100, 0), inv(5, 3, "0x00000000000000000000000000000000000000cc"), true, u(5), null, NOW);
        assertEquals(List.of("invoice payable", "vault may pay this invoice"), failed(c));
    }

    @Test
    void format() {
        assertEquals("12.5", PolicyChecker.fmt(BigInteger.valueOf(12_500_000)));
        assertEquals(BigInteger.valueOf(12_500_000), PolicyChecker.toBase(new java.math.BigDecimal("12.5")));
        assertFalse(PolicyChecker.fmt(BigInteger.ZERO).isEmpty());
    }
}
