package com.billtosheet.ocr;

import com.billtosheet.ocr.ReceiptData.DocumentInfo;
import com.billtosheet.ocr.ReceiptData.DocumentType;
import com.billtosheet.ocr.ReceiptData.LineItem;
import com.billtosheet.ocr.ReceiptData.PageInfo;
import com.billtosheet.ocr.ReceiptData.Party;
import com.billtosheet.ocr.ReceiptData.Summary;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Coerces loosely typed provider output (e.g. JSON from a Vision LLM parsed into a Map)
 * into {@link ReceiptData}: "1,234.50" -> 1234.5, missing objects -> empty, page clamped.
 */
public final class ReceiptNormalizer {

    private ReceiptNormalizer() {}

    public static double toNumber(Object value, double fallback) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : fallback;
        }
        if (!(value instanceof String s)) return fallback;
        String cleaned = s.replaceAll("(?i)[฿,\\s]|บาท|THB", "");
        if (cleaned.isEmpty()) return fallback;
        try {
            double d = Double.parseDouble(cleaned);
            return Double.isFinite(d) ? d : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static String str(Object value) {
        if (value == null) return null;
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    static Party party(Object raw) {
        Map<String, Object> p = obj(raw);
        return new Party(str(p.get("name")), str(p.get("tax_id")), str(p.get("branch")), str(p.get("address")), str(p.get("phone")));
    }

    public static ReceiptData fromMap(Map<String, Object> raw) {
        Map<String, Object> doc = obj(raw.get("document"));
        Map<String, Object> summary = obj(raw.get("summary"));
        Map<String, Object> page = obj(raw.get("page"));
        double defaultVatRate = toNumber(summary.get("vat_rate"), 7);

        List<LineItem> items = new ArrayList<>();
        if (raw.get("items") instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                Map<String, Object> it = obj(list.get(i));
                double preTax = toNumber(it.get("pre_tax_amount"), 0);
                double vat = toNumber(it.get("vat_amount"), 0);
                items.add(new LineItem(
                        (int) toNumber(it.get("line_no"), i + 1),
                        str(it.get("description")) == null ? "" : str(it.get("description")),
                        toNumber(it.get("quantity"), 1),
                        str(it.get("unit")),
                        toNumber(it.get("unit_price"), 0),
                        toNumber(it.get("discount"), 0),
                        preTax,
                        toNumber(it.get("vat_rate"), defaultVatRate),
                        vat,
                        toNumber(it.get("total_amount"), preTax + vat)));
            }
        }

        int total = Math.max(1, (int) toNumber(page.get("total"), 1));
        int current = Math.min(total, Math.max(1, (int) toNumber(page.get("current"), 1)));
        Object wht = summary.get("withholding_tax");

        return new ReceiptData(
                party(raw.get("vendor")),
                new DocumentInfo(
                        DocumentType.parse(doc.get("type")),
                        str(doc.get("receipt_no")),
                        str(doc.get("issue_date")),
                        str(doc.get("currency")) == null ? "THB" : str(doc.get("currency")),
                        str(doc.get("reference_no"))),
                party(raw.get("customer")),
                items,
                new Summary(
                        toNumber(summary.get("sub_total"), 0),
                        toNumber(summary.get("discount_total"), 0),
                        defaultVatRate,
                        toNumber(summary.get("vat_amount"), 0),
                        toNumber(summary.get("grand_total"), 0),
                        wht == null ? null : toNumber(wht, 0),
                        str(summary.get("amount_in_words"))),
                new PageInfo(current, total, str(page.get("label"))));
    }

    /** Fills nulls in a typed result coming from a provider. */
    public static ReceiptData normalize(ReceiptData d) {
        if (d == null) return fromMap(Map.of());
        DocumentInfo doc = d.document() == null
                ? new DocumentInfo(DocumentType.UNKNOWN, null, null, "THB", null)
                : new DocumentInfo(d.document().type() == null ? DocumentType.UNKNOWN : d.document().type(),
                        d.document().receiptNo(), d.document().issueDate(),
                        d.document().currency() == null ? "THB" : d.document().currency(), d.document().referenceNo());
        Summary summary = d.summary() == null ? new Summary(0, 0, 7, 0, 0, null, null) : d.summary();
        PageInfo page = d.page() == null ? new PageInfo(1, 1, null) : d.page();
        int total = Math.max(1, page.total());
        page = new PageInfo(Math.min(total, Math.max(1, page.current())), total, page.label());
        return new ReceiptData(
                d.vendor() == null ? Party.empty() : d.vendor(), doc,
                d.customer() == null ? Party.empty() : d.customer(), d.items(), summary, page);
    }
}
