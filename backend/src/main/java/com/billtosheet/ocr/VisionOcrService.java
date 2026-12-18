package com.billtosheet.ocr;

import com.billtosheet.config.AppProperties;
import com.billtosheet.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * OCR adapter. Every {@link OcrProvider} bean is registered by name; OCR_PROVIDER picks one and
 * falls back to "mock" so the app always runs locally.
 */
@Service
public class VisionOcrService {

    private static final Logger log = LoggerFactory.getLogger(VisionOcrService.class);

    private final Map<String, OcrProvider> providers;
    private final OcrProvider active;

    public VisionOcrService(List<OcrProvider> providerBeans, AppProperties props) {
        this.providers = providerBeans.stream().collect(Collectors.toUnmodifiableMap(OcrProvider::name, Function.identity()));
        String wanted = props.ocrProvider() == null ? "mock" : props.ocrProvider();
        OcrProvider p = providers.get(wanted);
        if (p == null) {
            log.warn("Unknown OCR_PROVIDER \"{}\", falling back to \"mock\"", wanted);
            p = providers.get("mock");
        }
        this.active = p;
        log.info("OCR provider: {}", active.name());
    }

    public OcrProvider activeProvider() {
        return active;
    }

    /** Run OCR + structured extraction with the active provider. */
    public OcrResult runVisionOcr(byte[] buffer, String mimeType) {
        return runVisionOcr(buffer, mimeType, active);
    }

    public OcrResult runVisionOcr(byte[] buffer, String mimeType, OcrProvider provider) {
        if (buffer == null || buffer.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_IMAGE", "Image is empty");
        }
        OcrProvider.Extraction result;
        try {
            result = provider.extract(buffer, mimeType);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OCR_INTERRUPTED", "OCR was interrupted");
        } catch (Exception e) {
            log.error("OCR provider \"{}\" failed", provider.name(), e);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "OCR_FAILED", "OCR provider failed to process the image");
        }
        String rawText = result == null || result.rawText() == null ? "" : result.rawText();
        return new OcrResult(provider.name(), rawText, ReceiptNormalizer.normalize(result == null ? null : result.data()));
    }
}
