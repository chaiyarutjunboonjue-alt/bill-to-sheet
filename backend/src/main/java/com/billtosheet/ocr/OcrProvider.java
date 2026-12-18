package com.billtosheet.ocr;

/**
 * OCR provider contract. Implement this as a Spring bean to wire a real Vision LLM or
 * Document AI SDK (e.g. Claude / Gemini vision with schema/thai-receipt.schema.json as the
 * structured-output schema, Google Document AI, Azure Document Intelligence).
 *
 * <p>Providers that get loosely typed JSON back should run it through
 * {@link ReceiptNormalizer#fromMap(java.util.Map)}.
 */
public interface OcrProvider {

    /** Name used in OCR_PROVIDER and in the cache key. */
    String name();

    /**
     * Part of the OCR cache key. Include anything that changes the output (e.g. the model name)
     * so switching models never serves stale results.
     */
    default String cacheTag() {
        return name();
    }

    /** Raw text plus structured data extracted from the image. */
    Extraction extract(byte[] image, String mimeType) throws Exception;

    record Extraction(String rawText, ReceiptData data) {}
}
