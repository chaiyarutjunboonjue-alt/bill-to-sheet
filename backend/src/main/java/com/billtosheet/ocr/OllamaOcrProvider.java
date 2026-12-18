package com.billtosheet.ocr;

import com.billtosheet.config.AppProperties;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * OCR with a LOCAL vision model served by Ollama (https://ollama.com). The image never leaves
 * this machine: the request goes to OLLAMA_BASE_URL (default http://localhost:11434).
 *
 * <p>Uses Ollama structured outputs: the receipt JSON Schema is sent as {@code format}, so the
 * model must answer with JSON matching it. Enable with OCR_PROVIDER=ollama and pick the model
 * with OLLAMA_MODEL (default qwen3-vl:4b; qwen3-vl:8b when 8 GB+ VRAM is free).
 */
@Component
public class OllamaOcrProvider implements OcrProvider {

    private static final Logger log = LoggerFactory.getLogger(OllamaOcrProvider.class);

    static final String SYSTEM_PROMPT = """
            You are an OCR and data-extraction engine for Thai receipts and tax invoices
            (ใบเสร็จรับเงิน / ใบกำกับภาษี / ใบแจ้งหนี้). Read the image carefully and return ONLY JSON
            matching the provided schema.

            Rules:
            - raw_text: all text visible in the image, top to bottom, keeping line breaks. Keep Thai as Thai.
            - Numbers are plain JSON numbers without commas or currency symbols (1,234.50 -> 1234.5).
            - issue_date must be Gregorian yyyy-MM-dd. Thai documents often use Buddhist Era years:
              subtract 543 (e.g. 18/12/2569 -> 2026-12-18).
            - tax_id is the 13-digit เลขประจำตัวผู้เสียภาษี. branch: "00000" for สำนักงานใหญ่, else the branch number.
            - items: one entry per line item. pre_tax_amount is the line amount before VAT.
              If the document only shows VAT-inclusive prices, compute pre_tax_amount = total / 1.07.
            - summary.sub_total is the total before VAT (รวมเป็นเงิน), vat_amount is ภาษีมูลค่าเพิ่ม,
              grand_total is จำนวนเงินรวมทั้งสิ้น.
            - page: if the document shows a page number such as "1/2", "หน้า 1 จาก 2" or "1 of 2",
              set current/total and copy it to label; otherwise current=1, total=1.
            - Use null for anything not visible. Never invent values.
            """;

    private final AppProperties.Ollama cfg;
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final Map<String, Object> format;

    @Autowired
    public OllamaOcrProvider(AppProperties props, ObjectMapper mapper) throws IOException {
        this(props.ollama(), mapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
    }

    OllamaOcrProvider(AppProperties.Ollama cfg, ObjectMapper mapper, HttpClient http) throws IOException {
        this.cfg = cfg;
        this.mapper = mapper;
        this.http = http;
        this.format = buildFormat(mapper);
    }

    @Override
    public String name() {
        return "ollama";
    }

    @Override
    public String cacheTag() {
        return "ollama:" + cfg.model();
    }

    /** Receipt schema + a top-level raw_text field, so one call returns both text and structure. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> buildFormat(ObjectMapper mapper) throws IOException {
        Map<String, Object> schema;
        try (InputStream in = new ClassPathResource("schema/thai-receipt.schema.json").getInputStream()) {
            schema = mapper.readValue(in, new TypeReference<LinkedHashMap<String, Object>>() {});
        }
        schema.remove("$schema");
        schema.remove("$id");
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("raw_text", Map.of("type", "string"));
        props.putAll((Map<String, Object>) schema.get("properties"));
        schema.put("properties", props);
        List<Object> required = new java.util.ArrayList<>(List.of("raw_text"));
        required.addAll((List<Object>) schema.get("required"));
        schema.put("required", required);
        return schema;
    }

    @Override
    public Extraction extract(byte[] image, String mimeType) throws Exception {
        String b64 = Base64.getEncoder().encodeToString(toOllamaImage(image, mimeType));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.model());
        body.put("stream", false);
        body.put("keep_alive", cfg.keepAlive());
        body.put("format", format);
        body.put("options", Map.of("temperature", 0, "num_ctx", 8192));
        body.put("messages", List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", "Extract this receipt/invoice.", "images", List.of(b64))));

        HttpRequest request = HttpRequest.newBuilder(URI.create(cfg.baseUrl() + "/api/chat"))
                .timeout(Duration.ofSeconds(cfg.timeoutSeconds()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();

        long started = System.nanoTime();
        HttpResponse<String> res;
        try {
            res = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (ConnectException e) {
            throw new IllegalStateException("Cannot reach Ollama at " + cfg.baseUrl() + ". Is `ollama serve` running?", e);
        } catch (HttpTimeoutException e) {
            throw new IllegalStateException("Ollama did not answer within " + cfg.timeoutSeconds() + "s", e);
        }
        if (res.statusCode() != 200) {
            throw new IllegalStateException("Ollama returned HTTP " + res.statusCode() + ": " + truncate(res.body()));
        }

        Map<String, Object> envelope = mapper.readValue(res.body(), new TypeReference<Map<String, Object>>() {});
        Object message = envelope.get("message");
        Object content = message instanceof Map<?, ?> m ? m.get("content") : null;
        if (!(content instanceof String json) || json.isBlank()) {
            throw new IllegalStateException("Ollama response had no message.content");
        }
        Map<String, Object> parsed = mapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        Object raw = parsed.get("raw_text");
        log.info("Ollama {} extracted receipt in {} ms", cfg.model(), (System.nanoTime() - started) / 1_000_000);

        return new Extraction(raw == null ? "" : raw.toString(), ReceiptNormalizer.fromMap(parsed));
    }

    /** Ollama reliably decodes PNG and JPEG; convert other formats (e.g. GIF) to PNG when possible. */
    static byte[] toOllamaImage(byte[] image, String mimeType) throws IOException {
        if ("image/png".equals(mimeType) || "image/jpeg".equals(mimeType)) return image;
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(image));
        if (img == null) return image; // e.g. WebP without an ImageIO plugin: let Ollama try
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static String truncate(String s) {
        return s == null ? "" : s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}
