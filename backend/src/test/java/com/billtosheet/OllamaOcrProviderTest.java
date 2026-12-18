package com.billtosheet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billtosheet.config.AppProperties;
import com.billtosheet.ocr.OcrProvider.Extraction;
import com.billtosheet.ocr.OllamaOcrProvider;
import com.billtosheet.validation.ReceiptValidator;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Runs the Ollama provider against a fake /api/chat endpoint (no model needed). */
class OllamaOcrProviderTest {

    final ObjectMapper mapper = JsonMapper.builder().build();
    HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    OllamaOcrProvider providerAgainst(String responseBody, int status, AtomicReference<String> captured) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", ex -> {
            captured.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        var cfg = new AppProperties.Ollama("http://127.0.0.1:" + server.getAddress().getPort() + "/", "qwen3-vl:4b", 10, "1m");
        var ctor = OllamaOcrProvider.class.getDeclaredConstructor(AppProperties.Ollama.class, ObjectMapper.class, HttpClient.class);
        ctor.setAccessible(true);
        return ctor.newInstance(cfg, mapper, HttpClient.newHttpClient());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsImageAndSchemaAndParsesStructuredOutput() throws Exception {
        Map<String, Object> modelJson = Map.of(
                "raw_text", "ร้านทดสอบ\nหน้า 1/2",
                "vendor", Map.of("name", "ร้านทดสอบ", "tax_id", "0105560000001"),
                "document", Map.of("type", "tax_invoice", "receipt_no", "A-1", "issue_date", "2026-12-18", "currency", "THB"),
                "customer", Map.of(),
                "items", List.of(Map.of("line_no", 1, "description", "ชา", "quantity", 1, "unit_price", 100, "pre_tax_amount", 100)),
                "summary", Map.of("sub_total", "100.00", "vat_amount", 7, "grand_total", 107),
                "page", Map.of("current", 1, "total", 2, "label", "1/2"));
        String envelope = mapper.writeValueAsString(Map.of("model", "qwen3-vl:4b", "done", true,
                "message", Map.of("role", "assistant", "content", mapper.writeValueAsString(modelJson))));
        AtomicReference<String> captured = new AtomicReference<>();
        OllamaOcrProvider p = providerAgainst(envelope, 200, captured);

        Extraction ex = p.extract(ApiIntegrationTest.PNG, "image/png");

        assertThat(ex.rawText()).contains("ร้านทดสอบ");
        assertThat(ex.data().vendor().taxId()).isEqualTo("0105560000001");
        assertThat(ex.data().summary().subTotal()).isEqualTo(100.0);
        assertThat(ex.data().page().total()).isEqualTo(2);
        assertThat(ReceiptValidator.validateReceipt(ex.data())).extracting(w -> w.code()).containsExactly("MULTI_PAGE");
        assertThat(p.cacheTag()).isEqualTo("ollama:qwen3-vl:4b");

        Map<String, Object> req = mapper.readValue(captured.get(), new TypeReference<Map<String, Object>>() {});
        assertThat(req).containsEntry("model", "qwen3-vl:4b").containsEntry("stream", false);
        @SuppressWarnings("unchecked") Map<String, Object> format = (Map<String, Object>) req.get("format");
        assertThat((List<Object>) format.get("required")).contains("raw_text", "vendor", "items", "summary", "page");
        assertThat(captured.get()).contains("iVBORw0KGgo"); // base64 PNG sent in messages[].images
    }

    @Test
    void reportsOllamaErrors() throws Exception {
        OllamaOcrProvider p = providerAgainst("{\"error\":\"model 'qwen3-vl:4b' not found\"}", 404, new AtomicReference<>());
        assertThatThrownBy(() -> p.extract(ApiIntegrationTest.PNG, "image/png")).hasMessageContaining("HTTP 404").hasMessageContaining("not found");
    }
}
