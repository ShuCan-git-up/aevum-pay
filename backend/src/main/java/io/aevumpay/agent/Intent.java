package io.aevumpay.agent;

import java.math.BigDecimal;

/**
 * What the owner asked for. Every field is optional except that at least one way to find an invoice
 * (merchant, invoice id or order id) should be present.
 *
 * @param merchant  merchant name or 0x address as written by the user
 * @param maxAmount upper bound in tUSD8 (human units), null = no bound beyond vault caps
 * @param invoiceId on-chain invoice id
 * @param orderId   merchant order id
 * @param parser    "llm:<model>" or "rules"
 * @param note      why the parser chose this, or why the LLM was skipped
 */
public record Intent(String merchant, BigDecimal maxAmount, Long invoiceId, String orderId, String parser, String note) {

    public boolean empty() {
        return (merchant == null || merchant.isBlank()) && invoiceId == null && (orderId == null || orderId.isBlank());
    }

    public Intent withParser(String p, String n) {
        return new Intent(merchant, maxAmount, invoiceId, orderId, p, n);
    }
}
