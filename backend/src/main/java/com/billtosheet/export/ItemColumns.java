package com.billtosheet.export;

import com.billtosheet.ocr.ReceiptData;
import com.billtosheet.ocr.ReceiptData.LineItem;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Shared flattening so CSV and XLSX always have identical columns. */
public final class ItemColumns {

    public enum Type { STRING, INTEGER, NUMBER, MONEY }

    public record Column(String header, Type type, Function<Row, Object> getter) {}

    /** One item flattened with its receipt's receipt_no / issue_date / vendor. */
    public record Row(ReceiptData receipt, LineItem item) {}

    public static final List<Column> COLUMNS = List.of(
            new Column("receipt_no", Type.STRING, r -> nz(r.receipt().document().receiptNo())),
            new Column("issue_date", Type.STRING, r -> nz(r.receipt().document().issueDate())),
            new Column("vendor_name", Type.STRING, r -> nz(r.receipt().vendor().name())),
            new Column("vendor_tax_id", Type.STRING, r -> nz(r.receipt().vendor().taxId())),
            new Column("line_no", Type.INTEGER, r -> r.item().lineNo()),
            new Column("description", Type.STRING, r -> nz(r.item().description())),
            new Column("quantity", Type.NUMBER, r -> r.item().quantity()),
            new Column("unit", Type.STRING, r -> nz(r.item().unit())),
            new Column("unit_price", Type.MONEY, r -> r.item().unitPrice()),
            new Column("discount", Type.MONEY, r -> r.item().discount()),
            new Column("pre_tax_amount", Type.MONEY, r -> r.item().preTaxAmount()),
            new Column("vat_rate", Type.NUMBER, r -> r.item().vatRate()),
            new Column("vat_amount", Type.MONEY, r -> r.item().vatAmount()),
            new Column("total_amount", Type.MONEY, r -> r.item().totalAmount()));

    private ItemColumns() {}

    static String nz(String s) {
        return s == null ? "" : s;
    }

    public static List<Row> flatten(ReceiptData data) {
        List<Row> rows = new ArrayList<>();
        for (LineItem it : data.items()) rows.add(new Row(data, it));
        return rows;
    }

    /** Summary sheet rows: [field, value]. */
    public static List<Object[]> summaryRows(ReceiptData d) {
        return List.of(
                new Object[] {"receipt_no", nz(d.document().receiptNo())},
                new Object[] {"issue_date", nz(d.document().issueDate())},
                new Object[] {"document_type", d.document().type().id()},
                new Object[] {"currency", nz(d.document().currency())},
                new Object[] {"vendor_name", nz(d.vendor().name())},
                new Object[] {"vendor_tax_id", nz(d.vendor().taxId())},
                new Object[] {"vendor_branch", nz(d.vendor().branch())},
                new Object[] {"vendor_address", nz(d.vendor().address())},
                new Object[] {"customer_name", nz(d.customer().name())},
                new Object[] {"customer_tax_id", nz(d.customer().taxId())},
                new Object[] {"customer_branch", nz(d.customer().branch())},
                new Object[] {"item_count", d.items().size()},
                new Object[] {"sub_total", d.summary().subTotal()},
                new Object[] {"discount_total", d.summary().discountTotal()},
                new Object[] {"vat_rate", d.summary().vatRate()},
                new Object[] {"vat_amount", d.summary().vatAmount()},
                new Object[] {"grand_total", d.summary().grandTotal()},
                new Object[] {"withholding_tax", d.summary().withholdingTax() == null ? "" : d.summary().withholdingTax()},
                new Object[] {"page", d.page().current() + " of " + d.page().total()});
    }

    /** Safe file name stem from receipt number or hash. */
    public static String fileStem(ReceiptData data, String hash) {
        String base = data.document().receiptNo() != null && !data.document().receiptNo().isBlank()
                ? data.document().receiptNo()
                : "receipt-" + hash.substring(0, 12);
        String safe = base.replaceAll("[^A-Za-z0-9._-]+", "_");
        safe = safe.length() > 80 ? safe.substring(0, 80) : safe;
        return safe.isEmpty() ? "receipt" : safe;
    }
}
