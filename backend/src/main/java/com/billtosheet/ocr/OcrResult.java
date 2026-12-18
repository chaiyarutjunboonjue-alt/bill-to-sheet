package com.billtosheet.ocr;

/** Output of runVisionOcr: provider name, raw OCR text and the typed receipt. */
public record OcrResult(String provider, String rawText, ReceiptData data) {}
