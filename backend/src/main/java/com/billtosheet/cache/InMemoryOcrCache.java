package com.billtosheet.cache;

import com.billtosheet.config.AppProperties;
import com.billtosheet.ocr.OcrResult;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** LRU + TTL cache. OcrResult is an immutable record, so values are safe to share. */
@Component
public class InMemoryOcrCache implements OcrCache {

    private record Entry(OcrResult value, long expiresAt) {}

    private final long ttlMillis;
    private final int maxEntries;
    private final Clock clock;
    private final LinkedHashMap<String, Entry> map;

    @Autowired
    public InMemoryOcrCache(AppProperties props) {
        this(props.cacheTtlSeconds(), props.cacheMaxEntries(), Clock.systemUTC());
    }

    public InMemoryOcrCache(int ttlSeconds, int maxEntries, Clock clock) {
        this.ttlMillis = ttlSeconds * 1000L;
        this.maxEntries = Math.max(1, maxEntries);
        this.clock = clock;
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > InMemoryOcrCache.this.maxEntries;
            }
        };
    }

    @Override
    public synchronized Optional<OcrResult> get(String key) {
        Entry e = map.get(key);
        if (e == null) return Optional.empty();
        if (e.expiresAt() <= clock.millis()) {
            map.remove(key);
            return Optional.empty();
        }
        return Optional.of(e.value());
    }

    @Override
    public synchronized void put(String key, OcrResult value) {
        map.put(key, new Entry(value, clock.millis() + ttlMillis));
    }

    @Override
    public synchronized int size() {
        return map.size();
    }
}
