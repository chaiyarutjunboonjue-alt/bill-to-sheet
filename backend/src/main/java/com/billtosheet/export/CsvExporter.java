package com.billtosheet.export;

import com.billtosheet.export.ItemColumns.Column;
import com.billtosheet.export.ItemColumns.Row;
import com.billtosheet.export.ItemColumns.Type;
import com.billtosheet.ocr.ReceiptData;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * CSV for Thai Excel: UTF-8 BOM, CRLF line endings, RFC 4180 quoting.
 * Items are flattened with receipt_no and issue_date.
 */
public final class CsvExporter {

    public static final String BOM = "\uFEFF";
    public static final String EOL = "\r\n";

    private static final Pattern NEEDS_QUOTES = Pattern.compile("[\",\r\n]|^\\s|\\s$");
    private static final Pattern FORMULA_START = Pattern.compile("^[=+\\-@\t\r]");

    private CsvExporter() {}

    /** Plain number text: 500.0 -> "500", 1.5 -> "1.5", never scientific notation. */
    static String number(double d) {
        if (!Double.isFinite(d)) return "";
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    /**
     * RFC 4180 field: quote when the field contains a comma, double quote, CR or LF
     * (or leading/trailing whitespace) and double any quotes. Text cells that start
     * with = + - @ are prefixed with ' to block spreadsheet formula injection.
     */
    public static String field(Object value, Type type) {
        if (value == null) return "";
        String text;
        if (value instanceof Number n && type != Type.STRING) {
            text = number(n.doubleValue());
        } else {
            text = value.toString();
            if (FORMULA_START.matcher(text).find()) text = "'" + text;
        }
        if (NEEDS_QUOTES.matcher(text).find()) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    public static String toCsvString(ReceiptData data) {
        StringBuilder sb = new StringBuilder(BOM);
        boolean first = true;
        for (Column c : ItemColumns.COLUMNS) {
            if (!first) sb.append(',');
            sb.append(field(c.header(), Type.STRING));
            first = false;
        }
        sb.append(EOL);
        for (Row row : ItemColumns.flatten(data)) {
            first = true;
            for (Column c : ItemColumns.COLUMNS) {
                if (!first) sb.append(',');
                sb.append(field(c.getter().apply(row), c.type()));
                first = false;
            }
            sb.append(EOL);
        }
        return sb.toString();
    }

    public static byte[] toCsv(ReceiptData data) {
        return toCsvString(data).getBytes(StandardCharsets.UTF_8);
    }
}
