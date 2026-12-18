package com.billtosheet.validation;

import com.billtosheet.ocr.ReceiptData;
import com.billtosheet.ocr.ReceiptData.LineItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Business-rule checks on an extracted receipt. Never throws; returns warnings. */
public final class ReceiptValidator {

    public static final double DEFAULT_TOLERANCE = 0.01;

    private static final List<Pattern> PAGE_PATTERNS = List.of(
            Pattern.compile("(?:page|หน้า|แผ่น(?:ที่)?)\\s*(\\d{1,3})\\s*(?:of|/|จาก|ใน)\\s*(\\d{1,3})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE),
            Pattern.compile("\\b(\\d{1,3})\\s*(?:of|จาก)\\s*(\\d{1,3})\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));

    public record PageRef(int current, int total) {}

    private ReceiptValidator() {}

    /** Round to satang (2 decimals) without binary float drift. */
    public static double round2(double n) {
        return BigDecimal.valueOf(n).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /** Detect "1 of 2", "หน้า 1/2", "Page 2 of 3" in a label or raw text. */
    public static PageRef parsePageLabel(String text) {
        if (text == null || text.isBlank()) return null;
        for (Pattern p : PAGE_PATTERNS) {
            Matcher m = p.matcher(text);
            if (m.find()) {
                int current = Integer.parseInt(m.group(1));
                int total = Integer.parseInt(m.group(2));
                if (current >= 1 && total >= current) return new PageRef(current, total);
            }
        }
        return null;
    }

    public static List<ValidationWarning> validateReceipt(ReceiptData extracted) {
        return validateReceipt(extracted, "", DEFAULT_TOLERANCE);
    }

    public static List<ValidationWarning> validateReceipt(ReceiptData extracted, String rawText, double tolerance) {
        List<ValidationWarning> warnings = new ArrayList<>();
        if (extracted == null) return warnings;
        List<LineItem> items = extracted.items();

        if (items.isEmpty()) {
            warnings.add(new ValidationWarning("NO_ITEMS", "warning", "No line items were detected", null));
        }

        // 1) sum(pre_tax_amount) vs summary.sub_total
        if (!items.isEmpty() && extracted.summary() != null) {
            BigDecimal sum = BigDecimal.ZERO;
            for (LineItem it : items) sum = sum.add(BigDecimal.valueOf(it.preTaxAmount()));
            double itemsSum = round2(sum.doubleValue());
            double subTotal = round2(extracted.summary().subTotal());
            double diff = round2(itemsSum - subTotal);
            if (Math.abs(diff) > tolerance) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("items_sum", itemsSum);
                details.put("sub_total", subTotal);
                details.put("difference", diff);
                warnings.add(new ValidationWarning("SUBTOTAL_MISMATCH", "warning",
                        String.format(Locale.ROOT, "ผลรวมรายการก่อน VAT (%.2f) ไม่ตรงกับยอดรวม sub_total (%.2f), ต่างกัน %.2f", itemsSum, subTotal, diff),
                        details));
            }
        }

        // 2) Multi-page documents (e.g. "1 of 2")
        PageRef page = null;
        if (extracted.page() != null && extracted.page().total() > 1) {
            page = new PageRef(extracted.page().current(), extracted.page().total());
        }
        if (page == null && extracted.page() != null) page = multi(parsePageLabel(extracted.page().label()));
        if (page == null) page = multi(parsePageLabel(rawText));
        if (page != null) {
            warnings.add(new ValidationWarning("MULTI_PAGE", "warning",
                    "เอกสารมีหลายหน้า (หน้า " + page.current() + " จาก " + page.total() + ") กรุณาแนบหน้าที่เหลือเพื่อให้ข้อมูลครบ",
                    Map.of("current", page.current(), "total", page.total())));
        }
        return warnings;
    }

    private static PageRef multi(PageRef p) {
        return p != null && p.total() > 1 ? p : null;
    }
}
