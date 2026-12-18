package com.billtosheet.cache;

import com.billtosheet.ocr.OcrResult;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

/**
 * SHA-256 buffer cache so json -> csv -> xlsx exports of the same image run OCR once.
 * Concurrent requests for the same image share a single in-flight OCR call.
 */
@Service
public class OcrCacheService {

    public record Lookup(OcrResult value, boolean hit) {}

    private final OcrCache cache;
    private final ConcurrentHashMap<String, CompletableFuture<OcrResult>> inflight = new ConcurrentHashMap<>();

    public OcrCacheService(OcrCache cache) {
        this.cache = cache;
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** Provider is part of the key so switching OCR engines never returns stale results. */
    public static String key(String hash, String provider) {
        return "ocr:" + provider + ":" + hash;
    }

    public boolean contains(String key) {
        return cache.get(key).isPresent();
    }

    public int size() {
        return cache.size();
    }

    public Lookup getOrCompute(String key, Supplier<OcrResult> compute) {
        Optional<OcrResult> cached = cache.get(key);
        if (cached.isPresent()) return new Lookup(cached.get(), true);

        CompletableFuture<OcrResult> mine = new CompletableFuture<>();
        CompletableFuture<OcrResult> existing = inflight.putIfAbsent(key, mine);
        if (existing != null) {
            return new Lookup(join(existing), true);
        }
        try {
            OcrResult value = compute.get();
            cache.put(key, value);
            mine.complete(value);
            return new Lookup(value, false);
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(key, mine);
        }
    }

    private static OcrResult join(CompletableFuture<OcrResult> f) {
        try {
            return f.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw e;
        }
    }
}
