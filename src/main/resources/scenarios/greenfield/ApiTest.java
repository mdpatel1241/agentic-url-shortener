package shortener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ApiTest {
    @TempDir
    Path folder;
    private Api api;

    private void start(String key) throws Exception {
        api = new Api(new LinkService(folder.resolve("links.jsonl"), Clock.systemUTC()), 0, key);
    }

    @AfterEach
    void stop() {
        api.stop();
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + path))
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void testCreateRedirectDelete() throws Exception {
        start(null);
        var created = send("POST", "/api/links", "{\"url\":\"https://example.com/page\",\"alias\":\"demo\"}");
        assertEquals(201, created.statusCode());
        assertTrue(created.body().contains("/demo\""), created.body());
        var redirect = send("GET", "/demo", "");
        assertEquals(301, redirect.statusCode());
        assertEquals("https://example.com/page", redirect.headers().firstValue("Location").orElseThrow());
        assertTrue(send("GET", "/api/links/demo/stats", "").body().contains("\"total\":1"));
        assertEquals(204, send("DELETE", "/api/links/demo", "").statusCode());
        assertEquals(404, send("GET", "/demo", "").statusCode());
    }

    @Test
    void testApiKey() throws Exception {
        start("secret");
        assertEquals(401, send("POST", "/api/links", "{}").statusCode());
        assertEquals(200, send("GET", "/health", "").statusCode());
    }

    @Test
    void testErrorFormat() throws Exception {
        start(null);
        assertEquals("{\"status\":404,\"error\":\"Not Found\",\"message\":\"there is no such link\",\"path\":\"/unknown\"}",
                send("GET", "/unknown", "").body());
        assertTrue(send("POST", "/api/links", "not json").body().contains("\"status\":400"));
        assertEquals(400, send("POST", "/api/links", "").statusCode());
        assertEquals(404, send("GET", "/nothing/here", "").statusCode());
        assertEquals(503, ErrorHandler.handle(new UncheckedIOException(new IOException("disk full")), "/").status());
        assertEquals(500, ErrorHandler.handle(new IllegalStateException("secret detail"), "/").status());
    }
}
