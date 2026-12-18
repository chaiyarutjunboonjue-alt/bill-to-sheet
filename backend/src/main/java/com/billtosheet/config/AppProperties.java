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
        boolean allowPlanHeader) {

    public static final long MAX_UPLOAD_BYTES = 8L * 1024 * 1024;

    public List<String> corsOriginList() {
        if (corsOrigins == null || corsOrigins.isBlank()) return List.of();
        return Arrays.stream(corsOrigins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
