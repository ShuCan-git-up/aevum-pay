package io.aevumpay.agent;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deterministic fallback parser for English and Chinese payment instructions. */
public final class RuleIntentParser {

    private static final Pattern ADDRESS = Pattern.compile("0x[0-9a-fA-F]{40}");
    private static final Pattern INVOICE_ID = Pattern.compile(
            "(?:invoice\\s*(?:id|no\\.?|number)?\\s*#?\\s*|#|发票\\s*(?:编号|号|id)?\\s*#?\\s*|第\\s*)(\\d{1,12})(?:\\s*号)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ORDER = Pattern.compile(
            "(?:order(?:\\s*(?:id|ref|no\\.?))?|订单(?:号)?)\\s*[:：#]?\\s*([A-Za-z][A-Za-z0-9_-]{1,60}|[0-9][A-Za-z0-9_-]*-[A-Za-z0-9_-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final String NUM = "(\\d+(?:\\.\\d{1,6})?)";
    private static final Pattern AMOUNT_BOUND = Pattern.compile(
            "(?:up\\s*to|at\\s*most|max(?:imum)?|no\\s*more\\s*than|under|below|less\\s*than|<=?|不超过|最多|上限|低于|小于)\\s*"
                    + NUM,
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AMOUNT_SUFFIX_CN = Pattern.compile(NUM + "\\s*(?:t?usd8?|u|刀|块|元)?\\s*(?:以内|以下|之内|内)");
    private static final Pattern AMOUNT_UNIT = Pattern.compile(NUM + "\\s*(?:t?usd8|usdt|usd|u\\b|刀|块|元)", Pattern.CASE_INSENSITIVE);
    private static final Pattern EN_MERCHANT = Pattern.compile(
            "(?:pay|settle|clear)\\s+(?:the\\s+)?(?:invoice\\s+(?:from|of|for)\\s+)?([A-Za-z0-9][A-Za-z0-9 &._-]{0,40}?)(?:'s|’s)\\s",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EN_FROM = Pattern.compile(
            "(?<!up\\s)(?:from|to|merchant)\\s+([A-Za-z][A-Za-z0-9&._-]*(?:\\s+[A-Z][A-Za-z0-9&._-]*)*)");
    private static final Pattern CN_MERCHANT = Pattern.compile("(?:付掉?|支付|结清|帮我付|付一下)\\s*(?:一下)?\\s*([\\p{IsHan}A-Za-z0-9 &._-]{1,30}?)\\s*(?:的|家|商户|\\d)");

    private RuleIntentParser() {}

    /**
     * @param knownMerchants merchant display names from the database; the longest one found in the text wins
     */
    public static Intent parse(String instruction, Collection<String> knownMerchants) {
        String text = instruction == null ? "" : instruction.trim();
        String merchant = null;

        Matcher addr = ADDRESS.matcher(text);
        if (addr.find()) {
            merchant = addr.group().toLowerCase(Locale.ROOT);
        }
        if (merchant == null && knownMerchants != null) {
            String lower = text.toLowerCase(Locale.ROOT);
            merchant = knownMerchants.stream()
                    .filter(n -> n != null && n.length() >= 2 && lower.contains(n.toLowerCase(Locale.ROOT)))
                    .max(Comparator.comparingInt(String::length))
                    .orElse(null);
        }
        if (merchant == null) {
            merchant = firstGroup(EN_MERCHANT, text);
        }
        if (merchant == null) {
            String m = firstGroup(CN_MERCHANT, text);
            if (m != null && !m.matches("(?i)(发票|invoice|the|my|我|这|那|一张|账单).*")) merchant = m;
        }
        if (merchant == null) {
            String m = firstGroup(EN_FROM, text);
            if (m != null && !m.matches("(?i)(the|my|vault|invoice|pay|max|at|most).*")) merchant = m;
        }

        Long invoiceId = null;
        Matcher id = INVOICE_ID.matcher(text);
        while (id.find()) {
            // "#12" or "invoice 12" — but not the amount in "50 以内"
            String after = text.substring(id.end()).trim();
            if (after.startsWith("以内") || after.matches("(?i)^(t?usd8|usd|u\\b|刀|块|元).*")) continue;
            invoiceId = Long.parseLong(id.group(1));
            break;
        }

        String orderId = firstGroup(ORDER, text);

        BigDecimal max = decimal(firstGroup(AMOUNT_BOUND, text));
        if (max == null) max = decimal(firstGroup(AMOUNT_SUFFIX_CN, text));
        if (max == null) max = decimal(firstGroup(AMOUNT_UNIT, text));

        if (merchant != null) merchant = merchant.trim();
        return new Intent(merchant, max, invoiceId, orderId, "rules", null);
    }

    private static String firstGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static BigDecimal decimal(String s) {
        return s == null ? null : new BigDecimal(s);
    }
}
