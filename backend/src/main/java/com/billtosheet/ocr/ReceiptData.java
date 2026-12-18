package com.billtosheet.ocr;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Typed schema for Thai receipts / tax invoices (ใบเสร็จรับเงิน / ใบกำกับภาษี).
 * Amounts are THB numbers; dates are ISO yyyy-MM-dd (Gregorian: providers must convert
 * Buddhist Era years, e.g. 2569 -> 2026). JSON field names are snake_case and match
 * src/main/resources/schema/thai-receipt.schema.json and the extension's messages.ts.
 */
public record ReceiptData(
        Party vendor,
        DocumentInfo document,
        Party customer,
        List<LineItem> items,
        Summary summary,
        PageInfo page) {

    public ReceiptData {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /** Seller or buyer. */
    public record Party(
            String name,
            @JsonProperty("tax_id") String taxId,
            String branch,
            String address,
            String phone) {
        public static Party empty() {
            return new Party(null, null, null, null, null);
        }
    }

    public enum DocumentType {
        @JsonProperty("receipt") RECEIPT,
        @JsonProperty("tax_invoice") TAX_INVOICE,
        @JsonProperty("receipt_tax_invoice") RECEIPT_TAX_INVOICE,
        @JsonProperty("invoice") INVOICE,
        @JsonProperty("abbreviated_tax_invoice") ABBREVIATED_TAX_INVOICE,
        @JsonProperty("unknown") UNKNOWN;

        public String id() {
            return name().toLowerCase();
        }

        public static DocumentType parse(Object raw) {
            if (raw == null) return UNKNOWN;
            for (DocumentType t : values()) if (t.id().equalsIgnoreCase(raw.toString().trim())) return t;
            return UNKNOWN;
        }
    }

    public record DocumentInfo(
            DocumentType type,
            @JsonProperty("receipt_no") String receiptNo,
            @JsonProperty("issue_date") String issueDate,
            String currency,
            @JsonProperty("reference_no") String referenceNo) {}

    public record LineItem(
            @JsonProperty("line_no") int lineNo,
            String description,
            double quantity,
            String unit,
            @JsonProperty("unit_price") double unitPrice,
            double discount,
            @JsonProperty("pre_tax_amount") double preTaxAmount,
            @JsonProperty("vat_rate") double vatRate,
            @JsonProperty("vat_amount") double vatAmount,
            @JsonProperty("total_amount") double totalAmount) {}

    public record Summary(
            @JsonProperty("sub_total") double subTotal,
            @JsonProperty("discount_total") double discountTotal,
            @JsonProperty("vat_rate") double vatRate,
            @JsonProperty("vat_amount") double vatAmount,
            @JsonProperty("grand_total") double grandTotal,
            @JsonProperty("withholding_tax") Double withholdingTax,
            @JsonProperty("amount_in_words") String amountInWords) {}

    /** e.g. current=1, total=2, label="1 of 2" */
    public record PageInfo(int current, int total, String label) {}
}
