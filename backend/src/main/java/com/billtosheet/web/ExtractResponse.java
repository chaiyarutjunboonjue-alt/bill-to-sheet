package com.billtosheet.web;

import com.billtosheet.ocr.ReceiptData;
import com.billtosheet.validation.ValidationWarning;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Body of POST /api/extract?format=json. "data" is Pro only and omitted for Free. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExtractResponse(
        boolean ok,
        String plan,
        boolean cached,
        String provider,
        String sha256,
        String rawText,
        List<ValidationWarning> warnings,
        ReceiptData data) {}
