package com.billtosheet;

import static org.assertj.core.api.Assertions.assertThat;

import com.billtosheet.cache.InMemoryOcrCache;
import com.billtosheet.cache.OcrCacheService;
import com.billtosheet.export.CsvExporter;
import com.billtosheet.export.ItemColumns.Type;
import com.billtosheet.export.XlsxExporter;
import com.billtosheet.ocr.OcrResult;
import com.billtosheet.ocr.ReceiptData;
import com.billtosheet.ocr.ReceiptNormalizer;
import com.billtosheet.validation.ReceiptValidator;
import com.billtosheet.validation.ValidationWarning;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class UnitTests {

    static final ReceiptData SAMPLE = ReceiptNormalizer.fromMap(Map.of(
            "vendor", Map.of("name", "ร้าน \"ดี\", จำกัด", "tax_id", "0105560000001"),
            "document", Map.of("type", "receipt", "receipt_no", "R-001", "issue_date", "2026-12-18"),
            "items", List.of(
                    Map.of("description", "ชา, เย็น", "quantity", 2, "unit_price", "1,000.50", "pre_tax_amount", "2,001.00", "vat_amount", 140.07),
                    Map.of("description", "line1\nline2", "quantity", 1, "unit_price", 99, "pre_tax_amount", 99),
                    Map.of("description", "=HYPERLINK(\"x\")", "quantity", 1, "unit_price", -10, "pre_tax_amount", -10)),
            "summary", Map.of("sub_total", 2100, "vat_amount", 147, "grand_total", 2247),
            "page", Map.of("current", 1, "total", 1)));

    static ReceiptData simple(double preTax, double subTotal, Map<String, Object> page) {
        return ReceiptNormalizer.fromMap(Map.of(
                "items", List.of(Map.of("pre_tax_amount", preTax)),
                "summary", Map.of("sub_total", subTotal),
                "page", page));
    }

    @Test
    void csvFieldQuotingAndFormulaGuard() {
        assertThat(CsvExporter.field("plain", Type.STRING)).isEqualTo("plain");
        assertThat(CsvExporter.field("a,b", Type.STRING)).isEqualTo("\"a,b\"");
        assertThat(CsvExporter.field("say \"hi\"", Type.STRING)).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(CsvExporter.field("a\r\nb", Type.STRING)).isEqualTo("\"a\r\nb\"");
        assertThat(CsvExporter.field("=1+1", Type.STRING)).isEqualTo("'=1+1");
        assertThat(CsvExporter.field(-10.0, Type.MONEY)).isEqualTo("-10");
        assertThat(CsvExporter.field(1.5, Type.MONEY)).isEqualTo("1.5");
        assertThat(CsvExporter.field(null, Type.STRING)).isEmpty();
    }

    @Test
    void csvHasBomCrlfAndFlattenedItems() {
        String text = CsvExporter.toCsvString(SAMPLE);
        assertThat(text).startsWith("\uFEFF").endsWith("\r\n");
        String[] lines = text.substring(1).split("\r\n");
        assertThat(lines[0]).startsWith("receipt_no,issue_date,vendor_name");
        assertThat(lines[1]).startsWith("R-001,2026-12-18,\"ร้าน \"\"ดี\"\", จำกัด\"");
        assertThat(lines[1]).contains("\"ชา, เย็น\"").contains(",2001,");
        assertThat(text).contains("\"line1\nline2\"").contains("\"'=HYPERLINK(\"\"x\"\")\"");
    }

    @Test
    void validatorFlagsSubtotalMismatch() {
        List<ValidationWarning> w = ReceiptValidator.validateReceipt(SAMPLE);
        ValidationWarning m = w.stream().filter(x -> x.code().equals("SUBTOTAL_MISMATCH")).findFirst().orElseThrow();
        assertThat(m.details()).containsEntry("items_sum", 2090.0).containsEntry("sub_total", 2100.0).containsEntry("difference", -10.0);
    }

    @Test
    void validatorIsFloatSafe() {
        ReceiptData d = ReceiptNormalizer.fromMap(Map.of(
                "items", List.of(Map.of("pre_tax_amount", 0.1), Map.of("pre_tax_amount", 0.2)),
                "summary", Map.of("sub_total", 0.3)));
        assertThat(ReceiptValidator.validateReceipt(d)).isEmpty();
    }

    @Test
    void validatorDetectsMultiPage() {
        assertThat(ReceiptValidator.validateReceipt(simple(1, 1, Map.of("current", 1, "total", 2))))
                .extracting(ValidationWarning::code).contains("MULTI_PAGE");
        assertThat(ReceiptValidator.parsePageLabel("หน้า 1/2")).isEqualTo(new ReceiptValidator.PageRef(1, 2));
        assertThat(ReceiptValidator.parsePageLabel("Page 2 of 3")).isEqualTo(new ReceiptValidator.PageRef(2, 3));
        assertThat(ReceiptValidator.parsePageLabel("1 of 2")).isEqualTo(new ReceiptValidator.PageRef(1, 2));
        assertThat(ReceiptValidator.validateReceipt(simple(1, 1, Map.of()), "blah\nหน้า 1 จาก 2", 0.01))
                .extracting(ValidationWarning::code).contains("MULTI_PAGE");
        assertThat(ReceiptValidator.validateReceipt(simple(1, 1, Map.of("label", "1 of 1")))).isEmpty();
    }

    @Test
    void xlsxHasNumericItemsAndSummarySheets() throws Exception {
        byte[] bytes = XlsxExporter.toXlsx(SAMPLE, List.of(new ValidationWarning("X", "warning", "warn", null)));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet items = wb.getSheet("Items");
            XSSFSheet summary = wb.getSheet("Summary");
            assertThat(items).isNotNull();
            assertThat(summary).isNotNull();
            assertThat(items.getRow(0).getCell(0).getStringCellValue()).isEqualTo("receipt_no");
            int preTax = -1;
            for (int c = 0; c < items.getRow(0).getLastCellNum(); c++) {
                if (items.getRow(0).getCell(c).getStringCellValue().equals("pre_tax_amount")) preTax = c;
            }
            assertThat(items.getRow(1).getCell(preTax).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(items.getRow(1).getCell(preTax).getNumericCellValue()).isEqualTo(2001.0);
            assertThat(items.getRow(4).getCell(preTax).getCellFormula()).isEqualTo("SUM(K2:K4)");
            boolean hasGrandTotal = false;
            for (int r = 0; r <= summary.getLastRowNum(); r++) {
                if (summary.getRow(r) != null && "grand_total".equals(summary.getRow(r).getCell(0).getStringCellValue())) {
                    hasGrandTotal = summary.getRow(r).getCell(1).getNumericCellValue() == 2247.0;
                }
            }
            assertThat(hasGrandTotal).isTrue();
        }
    }

    @Test
    void cacheComputesOnceEvictsAndExpires() throws Exception {
        AtomicLong now = new AtomicLong(0);
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
        InMemoryOcrCache store = new InMemoryOcrCache(10, 2, clock);
        OcrCacheService svc = new OcrCacheService(store);
        AtomicInteger calls = new AtomicInteger();
        OcrResult value = new OcrResult("mock", "t", SAMPLE);

        var pool = Executors.newFixedThreadPool(4);
        List<Future<OcrCacheService.Lookup>> futures = pool.invokeAll(List.of(
                () -> svc.getOrCompute("k", () -> { calls.incrementAndGet(); sleep(200); return value; }),
                () -> svc.getOrCompute("k", () -> { calls.incrementAndGet(); sleep(200); return value; }),
                () -> svc.getOrCompute("k", () -> { calls.incrementAndGet(); sleep(200); return value; })));
        for (var f : futures) assertThat(f.get().value()).isSameAs(value);
        pool.shutdown();
        assertThat(calls.get()).isEqualTo(1);
        assertThat(svc.getOrCompute("k", () -> value).hit()).isTrue();

        store.put("k2", value);
        store.put("k3", value);
        assertThat(store.get("k")).isEmpty(); // LRU evicted
        now.set(11_000);
        assertThat(store.get("k3")).isEmpty(); // TTL expired
    }

    @Test
    void normalizerCoercesLooseValues() {
        assertThat(ReceiptNormalizer.toNumber("฿1,234.50", 0)).isEqualTo(1234.5);
        assertThat(ReceiptNormalizer.toNumber("1 000 บาท", 0)).isEqualTo(1000);
        assertThat(ReceiptNormalizer.toNumber("abc", 7)).isEqualTo(7);
        assertThat(SAMPLE.items().get(0).unitPrice()).isEqualTo(1000.5);
        assertThat(SAMPLE.document().currency()).isEqualTo("THB");
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
