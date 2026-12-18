package com.billtosheet.ocr;

import com.billtosheet.cache.OcrCacheService;
import com.billtosheet.config.AppProperties;
import com.billtosheet.ocr.ReceiptData.DocumentInfo;
import com.billtosheet.ocr.ReceiptData.DocumentType;
import com.billtosheet.ocr.ReceiptData.LineItem;
import com.billtosheet.ocr.ReceiptData.PageInfo;
import com.billtosheet.ocr.ReceiptData.Party;
import com.billtosheet.ocr.ReceiptData.Summary;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Mock OCR provider: returns a realistic Thai tax invoice so the whole pipeline
 * (cache -> validation -> CSV/XLSX) runs locally with no external services.
 *
 * <p>MOCK_SCENARIO: ok (consistent), mismatch (items != sub_total), multipage ("1 of 2").
 */
@Component
public class MockOcrProvider implements OcrProvider {

    private final String scenario;

    public MockOcrProvider(AppProperties props) {
        this.scenario = props.mockScenario() == null ? "ok" : props.mockScenario().toLowerCase(Locale.ROOT);
    }

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public Extraction extract(byte[] image, String mimeType) throws InterruptedException {
        Thread.sleep(400); // simulate model latency so the UI loading state is visible

        // Deterministic per image, so the same image always yields the same receipt.
        String receiptNo = "INV2026-" + OcrCacheService.sha256(image).substring(0, 6).toUpperCase(Locale.ROOT);
        boolean multipage = scenario.equals("multipage");
        String pageLabel = multipage ? "1 of 2" : "1 of 1";

        List<LineItem> items = List.of(
                new LineItem(1, "กาแฟคั่วบด 250g (Arabica)", 2, "ถุง", 250, 0, 500, 7, 35, 535),
                new LineItem(2, "แก้วกระดาษ 8oz, \"Eco\"", 100, "ใบ", 1.5, 0, 150, 7, 10.5, 160.5),
                new LineItem(3, "ค่าจัดส่ง", 1, "ครั้ง", 50, 0, 50, 7, 3.5, 53.5));
        double subTotal = scenario.equals("mismatch") ? 750 : 700;
        double vat = Math.round(subTotal * 7) / 100.0;

        ReceiptData data = new ReceiptData(
                new Party("บริษัท ตัวอย่าง คอฟฟี่ จำกัด", "0105560000001", "00000",
                        "99/1 ถนนสุขุมวิท แขวงคลองเตย เขตคลองเตย กรุงเทพฯ 10110", "02-000-0000"),
                new DocumentInfo(DocumentType.RECEIPT_TAX_INVOICE, receiptNo, "2026-12-18", "THB", null),
                new Party("ห้างหุ้นส่วนจำกัด ลูกค้าดี", "0103550000002", "00001", "1 ถนนพหลโยธิน กรุงเทพฯ 10400", null),
                items,
                new Summary(subTotal, 0, 7, vat, subTotal + vat, null, null),
                new PageInfo(1, multipage ? 2 : 1, pageLabel));

        List<String> lines = new ArrayList<>(List.of(
                "[MOCK OCR - replace OCR_PROVIDER with a real Vision provider]",
                data.vendor().name(),
                "เลขประจำตัวผู้เสียภาษี " + data.vendor().taxId() + " สำนักงานใหญ่",
                data.vendor().address(),
                "ใบเสร็จรับเงิน/ใบกำกับภาษี",
                "เลขที่ " + receiptNo + "    วันที่ 18/12/2569",
                "ลูกค้า " + data.customer().name()));
        for (LineItem it : items) {
            lines.add(String.format(Locale.ROOT, "%d. %s  %s %s x %.2f = %.2f",
                    it.lineNo(), it.description(), fmt(it.quantity()), it.unit(), it.unitPrice(), it.preTaxAmount()));
        }
        lines.add(String.format(Locale.ROOT, "รวมเป็นเงิน %.2f", subTotal));
        lines.add(String.format(Locale.ROOT, "ภาษีมูลค่าเพิ่ม 7%% %.2f", vat));
        lines.add(String.format(Locale.ROOT, "จำนวนเงินรวมทั้งสิ้น %.2f", subTotal + vat));
        lines.add("หน้า " + pageLabel);
        lines.add("(input: " + mimeType + ", " + image.length + " bytes)");

        return new Extraction(String.join("\n", lines), data);
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }
}
