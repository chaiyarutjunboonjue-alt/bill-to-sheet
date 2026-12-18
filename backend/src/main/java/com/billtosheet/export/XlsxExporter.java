package com.billtosheet.export;

import com.billtosheet.export.ItemColumns.Column;
import com.billtosheet.export.ItemColumns.Row;
import com.billtosheet.export.ItemColumns.Type;
import com.billtosheet.ocr.ReceiptData;
import com.billtosheet.validation.ValidationWarning;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** .xlsx with an "Items" sheet (numeric columns stored as numbers) and a "Summary" sheet. */
public final class XlsxExporter {

    private static final Set<String> MONEY_SUMMARY = Set.of("sub_total", "discount_total", "vat_amount", "grand_total", "withholding_tax");
    private static final List<String> TOTAL_COLUMNS = List.of("discount", "pre_tax_amount", "vat_amount", "total_amount");

    private XlsxExporter() {}

    public static byte[] toXlsx(ReceiptData data, List<ValidationWarning> warnings) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.getProperties().getCoreProperties().setCreator("BillToSheet");
            DataFormat fmt = wb.createDataFormat();

            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle header = wb.createCellStyle();
            header.setFont(bold);
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(fmt.getFormat("#,##0.00"));
            CellStyle number = wb.createCellStyle();
            number.setDataFormat(fmt.getFormat("#,##0.####"));
            CellStyle integer = wb.createCellStyle();
            integer.setDataFormat(fmt.getFormat("0"));
            CellStyle moneyBold = wb.createCellStyle();
            moneyBold.cloneStyleFrom(money);
            moneyBold.setFont(bold);

            // ---- Items ------------------------------------------------------
            XSSFSheet items = wb.createSheet("Items");
            List<Column> cols = ItemColumns.COLUMNS;
            XSSFRow head = items.createRow(0);
            for (int c = 0; c < cols.size(); c++) {
                XSSFCell cell = head.createCell(c);
                cell.setCellValue(cols.get(c).header());
                cell.setCellStyle(header);
                Column col = cols.get(c);
                int width = col.header().equals("description") ? 40 : col.type() == Type.STRING ? 18 : 14;
                items.setColumnWidth(c, width * 256);
            }
            List<Row> rows = ItemColumns.flatten(data);
            for (int r = 0; r < rows.size(); r++) {
                XSSFRow row = items.createRow(r + 1);
                for (int c = 0; c < cols.size(); c++) {
                    Column col = cols.get(c);
                    Object v = col.getter().apply(rows.get(r));
                    XSSFCell cell = row.createCell(c);
                    if (col.type() == Type.STRING) {
                        cell.setCellValue(v == null ? "" : v.toString());
                    } else {
                        cell.setCellValue(v instanceof Number n ? n.doubleValue() : 0);
                        cell.setCellStyle(switch (col.type()) {
                            case MONEY -> money;
                            case INTEGER -> integer;
                            default -> number;
                        });
                    }
                }
            }
            items.createFreezePane(0, 1);
            if (!rows.isEmpty()) {
                items.setAutoFilter(new CellRangeAddress(0, rows.size(), 0, cols.size() - 1));
                // Totals row with live formulas, so edits in Excel recalculate.
                XSSFRow totals = items.createRow(rows.size() + 1);
                int descCol = indexOf("description");
                XSSFCell label = totals.createCell(descCol);
                label.setCellValue("TOTAL");
                label.setCellStyle(header);
                for (String key : TOTAL_COLUMNS) {
                    int c = indexOf(key);
                    String letter = CellReference.convertNumToColString(c);
                    XSSFCell cell = totals.createCell(c);
                    cell.setCellFormula("SUM(" + letter + "2:" + letter + (rows.size() + 1) + ")");
                    cell.setCellStyle(moneyBold);
                }
                wb.setForceFormulaRecalculation(true);
            }

            // ---- Summary ----------------------------------------------------
            XSSFSheet summary = wb.createSheet("Summary");
            summary.setColumnWidth(0, 22 * 256);
            summary.setColumnWidth(1, 60 * 256);
            XSSFRow sh = summary.createRow(0);
            sh.createCell(0).setCellValue("field");
            sh.createCell(1).setCellValue("value");
            sh.getCell(0).setCellStyle(header);
            sh.getCell(1).setCellStyle(header);
            CellStyle moneyRight = wb.createCellStyle();
            moneyRight.cloneStyleFrom(money);
            moneyRight.setAlignment(HorizontalAlignment.RIGHT);
            CellStyle numberRight = wb.createCellStyle();
            numberRight.cloneStyleFrom(number);
            numberRight.setAlignment(HorizontalAlignment.RIGHT);

            int r = 1;
            for (Object[] kv : ItemColumns.summaryRows(data)) {
                XSSFRow row = summary.createRow(r++);
                row.createCell(0).setCellValue(kv[0].toString());
                XSSFCell cell = row.createCell(1);
                if (kv[1] instanceof Number n) {
                    cell.setCellValue(n.doubleValue());
                    cell.setCellStyle(MONEY_SUMMARY.contains(kv[0].toString()) ? moneyRight : numberRight);
                } else {
                    cell.setCellValue(kv[1].toString());
                }
            }
            if (warnings != null && !warnings.isEmpty()) {
                r++;
                Font red = wb.createFont();
                red.setBold(true);
                red.setColor(IndexedColors.DARK_RED.getIndex());
                CellStyle warnStyle = wb.createCellStyle();
                warnStyle.setFont(red);
                XSSFCell title = summary.createRow(r++).createCell(0);
                title.setCellValue("warnings");
                title.setCellStyle(warnStyle);
                for (ValidationWarning w : warnings) {
                    XSSFRow row = summary.createRow(r++);
                    row.createCell(0).setCellValue(w.code());
                    row.createCell(1).setCellValue(w.message());
                }
            }

            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to build XLSX", e);
        }
    }

    private static int indexOf(String header) {
        for (int i = 0; i < ItemColumns.COLUMNS.size(); i++) {
            if (ItemColumns.COLUMNS.get(i).header().equals(header)) return i;
        }
        throw new IllegalArgumentException(header);
    }
}
