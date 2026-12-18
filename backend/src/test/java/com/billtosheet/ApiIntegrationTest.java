package com.billtosheet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"billtosheet.free-daily-quota=2", "billtosheet.allow-plan-header=true", "billtosheet.cors-origins="})
class ApiIntegrationTest {

    static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=");

    @LocalServerPort
    int port;

    final HttpClient http = HttpClient.newHttpClient();

    static byte[] png(String seed) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PNG);
        out.writeBytes(seed.getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    record Part(byte[] bytes, String type, String name) {}

    HttpResponse<byte[]> extract(String format, String plan, String installId, Part part) throws Exception {
        String boundary = "----bts" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (part != null) {
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"" + part.name()
                    + "\"\r\nContent-Type: " + part.type() + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.writeBytes(part.bytes());
            body.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        body.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/extract" + (format == null ? "" : "?format=" + format)))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("x-install-id", installId)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        if (plan != null) b.header("x-plan", plan);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    static String text(HttpResponse<byte[]> r) {
        return new String(r.body(), StandardCharsets.UTF_8);
    }

    @Test
    void freeJsonReturnsRawTextOnly() throws Exception {
        var res = extract(null, null, "free-install-1", new Part(png("free"), "image/png", "a.png"));
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(text(res)).contains("\"plan\":\"free\"").contains("\"rawText\":\"[MOCK OCR").doesNotContain("\"data\"");
        assertThat(res.headers().firstValue("X-Quota-Limit")).hasValue("2");
    }

    @Test
    void freePlanCannotExport() throws Exception {
        var res = extract("csv", null, "free-install-2", new Part(png("free2"), "image/png", "a.png"));
        assertThat(res.statusCode()).isEqualTo(403);
        assertThat(text(res)).contains("PLAN_REQUIRED");
    }

    @Test
    void proJsonThenCsvThenXlsxHitsCache() throws Exception {
        byte[] img = png("pro-cache");
        var r1 = extract("json", "pro", "pro-install-1", new Part(img, "image/png", "a.png"));
        assertThat(r1.statusCode()).isEqualTo(200);
        assertThat(r1.headers().firstValue("X-Cache")).hasValue("MISS");
        assertThat(text(r1)).contains("\"tax_id\":\"0105560000001\"").contains("\"pre_tax_amount\":500.0").contains("\"warnings\":[]");

        var r2 = extract("csv", "pro", "pro-install-1", new Part(img, "image/png", "a.png"));
        assertThat(r2.statusCode()).isEqualTo(200);
        assertThat(r2.headers().firstValue("X-Cache")).hasValue("HIT");
        assertThat(r2.headers().firstValue("Content-Disposition").orElse("")).contains(".csv");
        assertThat(r2.body()[0] & 0xff).isEqualTo(0xEF);
        assertThat(r2.body()[1] & 0xff).isEqualTo(0xBB);
        assertThat(r2.body()[2] & 0xff).isEqualTo(0xBF);

        var r3 = extract("xlsx", "pro", "pro-install-1", new Part(img, "image/png", "a.png"));
        assertThat(r3.statusCode()).isEqualTo(200);
        assertThat(r3.headers().firstValue("X-Cache")).hasValue("HIT");
        assertThat(new String(r3.body(), 0, 2, StandardCharsets.US_ASCII)).isEqualTo("PK");
    }

    @Test
    void validationErrors() throws Exception {
        assertThat(extract("pdf", null, "err-install-1", new Part(png("e"), "image/png", "a.png")).statusCode()).isEqualTo(400);
        assertThat(extract("json", null, "err-install-1", null).statusCode()).isEqualTo(400);
        assertThat(extract("json", null, "err-install-1", new Part("%PDF-1.4".getBytes(), "application/pdf", "a.pdf")).statusCode()).isEqualTo(415);
        assertThat(extract("json", null, "err-install-1", new Part("not an image".getBytes(), "image/png", "a.png")).statusCode()).isEqualTo(415);
        byte[] big = new byte[8 * 1024 * 1024 + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        var tooBig = extract("json", null, "err-install-1", new Part(big, "image/png", "a.png"));
        assertThat(tooBig.statusCode()).isEqualTo(413);
        assertThat(text(tooBig)).contains("FILE_TOO_LARGE");
    }

    @Test
    void freeQuotaPerInstallIdAndCacheHitsAreFree() throws Exception {
        String id = "quota-install-xyz";
        assertThat(extract("json", null, id, new Part(png("q1"), "image/png", "a.png")).statusCode()).isEqualTo(200);
        assertThat(extract("json", null, id, new Part(png("q1"), "image/png", "a.png")).statusCode()).isEqualTo(200);
        assertThat(extract("json", null, id, new Part(png("q2"), "image/png", "a.png")).statusCode()).isEqualTo(200);
        var res = extract("json", null, id, new Part(png("q3"), "image/png", "a.png"));
        assertThat(res.statusCode()).isEqualTo(429);
        assertThat(res.headers().firstValue("X-Quota-Remaining")).hasValue("0");
    }

    @Test
    void corsAllowsExtensionOriginInDev() throws Exception {
        String origin = "chrome-extension://abcdefghijklmnopabcdefghijklmnop";
        var ok = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health")).header("Origin", origin).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(ok.headers().firstValue("Access-Control-Allow-Origin")).hasValue(origin);
        var bad = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health")).header("Origin", "https://evil.example").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(bad.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        var preflight = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/extract"))
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                        .header("Origin", origin)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "x-install-id,x-plan").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(preflight.statusCode()).isEqualTo(200);
    }

    @Test
    void meReportsQuotaWithoutConsuming() throws Exception {
        var res = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/me")).header("x-install-id", "me-install-123").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(res.body()).contains("\"plan\":\"free\"").contains("\"remaining\":2");
    }
}
