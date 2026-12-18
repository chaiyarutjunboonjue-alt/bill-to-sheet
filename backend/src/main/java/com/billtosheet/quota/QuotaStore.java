package com.billtosheet.quota;

import java.time.Instant;

/**
 * Free-tier daily quota per anonymous install id.
 * Pluggable: swap the in-memory bean for a Redis implementation (INCR + EXPIRE) in production.
 */
public interface QuotaStore {

    record QuotaStatus(boolean allowed, int used, int remaining, Instant resetAt) {}

    /** Current usage without consuming. */
    QuotaStatus peek(String id, int limit);

    /** Consume one unit if available. */
    QuotaStatus consume(String id, int limit);
}
