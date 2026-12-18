package com.billtosheet.cache;

import com.billtosheet.ocr.OcrResult;
import java.util.Optional;

/**
 * Pluggable OCR result cache keyed by "ocr:&lt;provider&gt;:&lt;sha256 of image bytes&gt;".
 * Swap the in-memory bean for Redis/Caffeine/etc. in production so the cache survives
 * restarts and is shared between instances.
 */
public interface OcrCache {
    Optional<OcrResult> get(String key);

    void put(String key, OcrResult value);

    int size();
}
