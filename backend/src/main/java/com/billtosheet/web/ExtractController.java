package com.billtosheet.web;

import com.billtosheet.cache.OcrCacheService;
import com.billtosheet.config.AppProperties;
import com.billtosheet.export.CsvExporter;
import com.billtosheet.export.ItemColumns;
import com.billtosheet.export.XlsxExporter;
import com.billtosheet.ocr.OcrProvider;
import com.billtosheet.ocr.OcrResult;
import com.billtosheet.ocr.VisionOcrService;
import com.billtosheet.plan.Plan;
import com.billtosheet.plan.PlanResolver;
import com.billtosheet.quota.QuotaStore;
import com.billtosheet.quota.QuotaStore.QuotaStatus;
import com.billtosheet.validation.ReceiptValidator;
import com.billtosheet.validation.ValidationWarning;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class ExtractController {

    static final List<String> FORMATS = List.of("json", "csv", "xlsx");
    static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final PlanResolver planResolver;
    private final QuotaStore quotaStore;
    private final OcrCacheService cache;
    private final VisionOcrService ocr;
    private final AppProperties props;

    public ExtractController(PlanResolver planResolver, QuotaStore quotaStore, OcrCacheService cache, VisionOcrService ocr, AppProperties props) {
        this.planResolver = planResolver;
        this.quotaStore = quotaStore;
        this.cache = cache;
        this.ocr = ocr;
        this.props = props;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("ok", true, "provider", ocr.activeProvider().name(), "cacheEntries", cache.size());
    }

    /** Plan + quota for the caller, without consuming quota. */
    @GetMapping("/api/me")
    public ResponseEntity<Map<String, Object>> me(HttpServletRequest request) {
        Plan plan = planResolver.resolve(request);
        QuotaStatus q = quotaStore.peek(PlanResolver.installId(request), props.freeDailyQuota());
        Map<String, Object> quota = new LinkedHashMap<>();
        quota.put("limit", plan == Plan.PRO ? null : props.freeDailyQuota());
        quota.put("remaining", plan == Plan.PRO ? null : q.remaining());
        quota.put("resetAt", plan == Plan.PRO ? null : q.resetAt().toString());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("plan", plan.id());
        body.put("quota", quota);
        return ResponseEntity.ok().headers(quotaHeaders(plan, q)).body(body);
    }

    /**
     * POST /api/extract?format=json|csv|xlsx (default json)
     * multipart/form-data, field "image" (png/jpeg/webp/gif, max 8MB).
     */
    @PostMapping(value = "/api/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> extract(
            @RequestParam(name = "format", defaultValue = "json") String formatParam,
            @RequestParam(name = "image", required = false) MultipartFile image,
            HttpServletRequest request) throws IOException {

        String format = formatParam.toLowerCase(Locale.ROOT);
        if (!FORMATS.contains(format)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FORMAT", "format must be one of " + String.join(", ", FORMATS));
        }
        Plan plan = planResolver.resolve(request);
        if (!format.equals("json")) PlanResolver.requirePro(plan, format.toUpperCase(Locale.ROOT) + " export");

        if (image == null || image.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "IMAGE_REQUIRED", "Send the image as multipart/form-data field \"image\"");
        }
        String declared = image.getContentType() == null ? "" : image.getContentType().toLowerCase(Locale.ROOT);
        if (!ImageSniffer.ALLOWED_MIME_TYPES.contains(declared)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "Only " + String.join(", ", ImageSniffer.ALLOWED_MIME_TYPES) + " are allowed");
        }
        byte[] bytes = image.getBytes();
        String detected = ImageSniffer.sniff(bytes);
        if (detected == null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "File content is not a supported image");
        }

        String hash = OcrCacheService.sha256(bytes);
        OcrProvider provider = ocr.activeProvider();
        String key = OcrCacheService.key(hash, provider.cacheTag());

        // Free tier: quota is consumed only when OCR actually runs (cache miss).
        QuotaStatus quota = null;
        if (plan == Plan.FREE) {
            String installId = PlanResolver.installId(request);
            boolean cached = cache.contains(key);
            quota = cached ? quotaStore.peek(installId, props.freeDailyQuota()) : quotaStore.consume(installId, props.freeDailyQuota());
            if (!cached && !quota.allowed()) {
                throw new QuotaExceededException(quotaHeaders(plan, quota), props.freeDailyQuota());
            }
        }

        OcrCacheService.Lookup lookup = cache.getOrCompute(key, () -> ocr.runVisionOcr(bytes, detected, provider));
        OcrResult result = lookup.value();
        List<ValidationWarning> warnings = plan == Plan.PRO
                ? ReceiptValidator.validateReceipt(result.data(), result.rawText(), ReceiptValidator.DEFAULT_TOLERANCE)
                : List.of();

        HttpHeaders headers = quotaHeaders(plan, quota);
        headers.set("X-Cache", lookup.hit() ? "HIT" : "MISS");
        String stem = ItemColumns.fileStem(result.data(), hash);

        return switch (format) {
            case "csv" -> {
                headers.setContentType(CSV);
                headers.setContentDisposition(ContentDisposition.attachment().filename(stem + ".csv", StandardCharsets.UTF_8).build());
                yield ResponseEntity.ok().headers(headers).body(CsvExporter.toCsv(result.data()));
            }
            case "xlsx" -> {
                headers.setContentType(XLSX);
                headers.setContentDisposition(ContentDisposition.attachment().filename(stem + ".xlsx", StandardCharsets.UTF_8).build());
                yield ResponseEntity.ok().headers(headers).body(XlsxExporter.toXlsx(result.data(), warnings));
            }
            default -> ResponseEntity.ok().headers(headers).body(new ExtractResponse(
                    true, plan.id(), lookup.hit(), result.provider(), hash, result.rawText(), warnings,
                    // Structured extraction is a Pro feature; Free gets text only.
                    plan == Plan.PRO ? result.data() : null));
        };
    }

    private HttpHeaders quotaHeaders(Plan plan, QuotaStatus quota) {
        HttpHeaders h = new HttpHeaders();
        h.set("X-Plan", plan.id());
        if (plan == Plan.PRO) {
            h.set("X-Quota-Limit", "unlimited");
            h.set("X-Quota-Remaining", "unlimited");
        } else if (quota != null) {
            h.set("X-Quota-Limit", String.valueOf(props.freeDailyQuota()));
            h.set("X-Quota-Remaining", String.valueOf(quota.remaining()));
            h.set("X-Quota-Reset", quota.resetAt().toString());
        }
        return h;
    }
}
