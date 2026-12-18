package com.billtosheet.quota;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Single-instance quota store with UTC day buckets. */
@Component
public class InMemoryQuotaStore implements QuotaStore {

    private record Entry(LocalDate day, int used) {}

    private final ConcurrentHashMap<String, Entry> map = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryQuotaStore() {
        this(Clock.systemUTC());
    }

    public InMemoryQuotaStore(Clock clock) {
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }

    private Instant resetAt() {
        return today().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private Entry current(String id) {
        LocalDate day = today();
        return map.compute(id, (k, e) -> e == null || !e.day().equals(day) ? new Entry(day, 0) : e);
    }

    @Override
    public QuotaStatus peek(String id, int limit) {
        Entry e = current(id);
        return new QuotaStatus(e.used() < limit, e.used(), Math.max(0, limit - e.used()), resetAt());
    }

    @Override
    public QuotaStatus consume(String id, int limit) {
        LocalDate day = today();
        boolean[] allowed = {false};
        Entry e = map.compute(id, (k, old) -> {
            Entry cur = old == null || !old.day().equals(day) ? new Entry(day, 0) : old;
            if (cur.used() >= limit) return cur;
            allowed[0] = true;
            return new Entry(day, cur.used() + 1);
        });
        return new QuotaStatus(allowed[0], e.used(), Math.max(0, limit - e.used()), resetAt());
    }
}
