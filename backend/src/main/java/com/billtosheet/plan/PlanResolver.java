package com.billtosheet.plan;

import com.billtosheet.config.AppProperties;
import com.billtosheet.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Resolves the caller's plan SERVER-SIDE.
 *
 * <pre>
 * ============================================================================
 *  MVP PLACEHOLDER - NOT SECURE
 *  The `x-plan` header is accepted only when billtosheet.allow-plan-header=true
 *  (ALLOW_PLAN_HEADER) so the Pro flow can be exercised locally. Anyone can
 *  send `x-plan: pro`. The "prod" Spring profile forces it off.
 *
 *  TODO(auth): replace with real license / JWT verification, e.g.
 *    1. Read `Authorization: Bearer <jwt>`.
 *    2. Verify signature + exp + aud against your auth provider's JWKS
 *       (spring-boot-starter-oauth2-resource-server + spring.security.oauth2.resourceserver.jwt.jwk-set-uri).
 *    3. Look up the subscription / license server-side (DB or billing provider)
 *       and derive the plan from THAT record, not from any client-supplied flag.
 *  Never trust client-supplied plan flags in production.
 * ============================================================================
 * </pre>
 */
@Component
public class PlanResolver {

    private static final Pattern INSTALL_ID = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    private final AppProperties props;

    public PlanResolver(AppProperties props) {
        this.props = props;
    }

    public Plan resolve(HttpServletRequest request) {
        Plan plan = Plan.FREE;

        // TODO(auth): Claims claims = licenseVerifier.verify(request.getHeader("Authorization"));
        //             plan = subscriptionRepository.planFor(claims.subject());

        if (props.allowPlanHeader()) {
            String header = request.getHeader("x-plan");
            if (header != null && header.trim().equalsIgnoreCase("pro")) {
                plan = Plan.PRO; // MVP PLACEHOLDER ONLY
            }
        }
        return plan;
    }

    /** Throws 403 PLAN_REQUIRED unless the plan is Pro. */
    public static void requirePro(Plan plan, String feature) {
        if (plan != Plan.PRO) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PLAN_REQUIRED", feature + " requires the Pro plan");
        }
    }

    /** Anonymous install id from the extension, used for free-tier quota. Falls back to client IP. */
    public static String installId(HttpServletRequest request) {
        String id = request.getHeader("x-install-id");
        if (id != null && INSTALL_ID.matcher(id).matches()) return id;
        return "ip:" + request.getRemoteAddr();
    }
}
