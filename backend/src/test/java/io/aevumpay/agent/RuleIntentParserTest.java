package io.aevumpay.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleIntentParserTest {

    private static final List<String> KNOWN = List.of("Acme", "low gas Shop", "Acme Cloud");

    @Test
    void english_merchantAndUpTo() {
        Intent i = RuleIntentParser.parse("pay Acme's invoice up to 50 tUSD8", List.of("Acme"));
        assertEquals("Acme", i.merchant());
        assertEquals(0, new BigDecimal("50").compareTo(i.maxAmount()));
        assertNull(i.invoiceId());
        assertEquals("rules", i.parser());
    }

    @Test
    void chinese_merchantAndYiNei() {
        Intent i = RuleIntentParser.parse("帮我付掉 Acme 50 以内的发票", List.of("Acme"));
        assertEquals("Acme", i.merchant());
        assertEquals(0, new BigDecimal("50").compareTo(i.maxAmount()));
        assertNull(i.invoiceId());
    }

    @Test
    void longestKnownMerchantWins_caseInsensitive() {
        Intent i = RuleIntentParser.parse("please pay the ACME CLOUD bill, max 12.5", KNOWN);
        assertEquals("Acme Cloud", i.merchant());
        assertEquals(0, new BigDecimal("12.5").compareTo(i.maxAmount()));
    }

    @Test
    void invoiceIdAndOrder() {
        Intent i = RuleIntentParser.parse("pay invoice #7 for order ORDER-2041", KNOWN);
        assertEquals(7L, i.invoiceId());
        assertEquals("ORDER-2041", i.orderId());
        Intent c = RuleIntentParser.parse("付一下发票 12，不超过 30 块", KNOWN);
        assertEquals(12L, c.invoiceId());
        assertEquals(0, new BigDecimal("30").compareTo(c.maxAmount()));
    }

    @Test
    void addressAsMerchant_unknownNameFromPattern() {
        Intent a = RuleIntentParser.parse("pay 0x65B55f8a662a1a44a29c58b0b0e2275fe7a58cc8 up to 5", KNOWN);
        assertEquals("0x65b55f8a662a1a44a29c58b0b0e2275fe7a58cc8", a.merchant());
        Intent b = RuleIntentParser.parse("pay Globex's invoice under 9 usd", KNOWN);
        assertEquals("Globex", b.merchant());
        assertEquals(0, new BigDecimal("9").compareTo(b.maxAmount()));
    }

    @Test
    void upTo_isNotAMerchant() {
        Intent i = RuleIntentParser.parse("pay invoice #2 up to 30", KNOWN);
        assertNull(i.merchant());
        assertEquals(2L, i.invoiceId());
        assertEquals(0, new BigDecimal("30").compareTo(i.maxAmount()));
        Intent c = RuleIntentParser.parse("帮我付掉 low gas Shop 20 以内的发票", KNOWN);
        assertEquals("low gas Shop", c.merchant());
        assertEquals(0, new BigDecimal("20").compareTo(c.maxAmount()));
        Intent e = RuleIntentParser.parse("send the payment to Initech, at most 5 tUSD8", KNOWN);
        assertEquals("Initech", e.merchant());
    }

    @Test
    void nonsense_isEmpty() {
        assertTrue(RuleIntentParser.parse("hello there", KNOWN).empty());
    }
}
