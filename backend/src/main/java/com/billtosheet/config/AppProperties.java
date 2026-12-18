package com.billtosheet.config;

import java.util.Arrays;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed view of the "billtosheet.*" settings in application.yml. */
@ConfigurationProperties(prefix = "billtosheet")
public record AppProperties(
        String corsOrigins,
        String ocrProvider,
        String mockScenario,
        int cacheTtlSeconds,
        int cacheMaxEntries,
        int freeDailyQuota,
        boolean allowPlanHeader,
        Ollama ollama) {

    /** Local Ollama vision model settings (OCR_PROVIDER=ollama). */
    public record Ollama(String baseUrl, String model, int timeoutSeconds, String keepAlive) {
        public Ollama {
            if (baseUrl == null || baseUrl.isBlank()) baseUrl = "http://localhost:11434";
            if (model == null || model.isBlank()) model = "qwen3-vl:4b";
            if (timeoutSeconds <= 0) timeoutSeconds = 180;
            if (keepAlive == null || keepAlive.isBlank()) keepAlive = "10m";
            baseUrl = baseUrl.replaceAll("/+$", "");
        }
    }

    public AppProperties {
        if (ollama == null) ollama = new Ollama(null, null, 0, null);
    }

    public static final long MAX_UPLOAD_BYTES = 8L * 1024 * 1024;

    public List<String> corsOriginList() {
        if (corsOrigins == null || corsOrigins.isBlank()) return List.of();
        return Arrays.stream(corsOrigins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
