package com.billtosheet.config;

import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.CorsRegistration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS for the Chrome extension, which calls the API from chrome-extension://&lt;id&gt;.
 * <ul>
 *   <li>Production: list exact origins in CORS_ORIGINS.</li>
 *   <li>Dev (CORS_ORIGINS empty, not "prod" profile): any chrome-extension:// origin and localhost.</li>
 * </ul>
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(WebConfig.class);

    private final AppProperties props;
    private final Environment env;

    public WebConfig(AppProperties props, Environment env) {
        this.props = props;
        this.env = env;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        CorsRegistration reg = registry.addMapping("/**")
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("Content-Type", "x-install-id", "x-plan", "Authorization")
                .exposedHeaders("Content-Disposition", "X-Plan", "X-Cache", "X-Quota-Limit", "X-Quota-Remaining", "X-Quota-Reset")
                .maxAge(600);

        List<String> origins = props.corsOriginList();
        boolean prod = Arrays.asList(env.getActiveProfiles()).contains("prod");
        if (!origins.isEmpty()) {
            reg.allowedOrigins(origins.toArray(String[]::new));
        } else if (!prod) {
            reg.allowedOriginPatterns("chrome-extension://*", "http://localhost:[*]", "http://127.0.0.1:[*]");
        } else {
            log.warn("CORS_ORIGINS is empty under the prod profile: all browser origins will be rejected");
            reg.allowedOrigins(new String[0]);
        }
    }
}
