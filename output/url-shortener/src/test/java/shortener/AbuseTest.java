package shortener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AbuseTest {
    @TempDir
    Path folder;

    private LinkService links() throws Exception {
        return new LinkService(folder.resolve("links.jsonl"), Clock.systemUTC());
    }

    @Test
    void testPrivateAddresses() throws Exception {
        LinkService links = links();
        for (String host : List.of("localhost", "127.0.0.1", "192.168.1.1", "169.254.169.254", "[::1]", "2130706433", "0x7f.1")) {
            assertThrows(LinkException.class, () -> links.create("http://" + host + "/", null), host);
        }
        links.create("https://www.example.co.uk:8443/ok", null);
    }

    @Test
    void testLimitPerClient() {
        RateLimiter limiter = new RateLimiter(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 0; i < RateLimiter.PER_MINUTE; i++) {
            assertTrue(limiter.allows("a"));
        }
        assertFalse(limiter.allows("a"));
        assertTrue(limiter.allows("b"));
    }

    @Test
    void testRedirectsNotLimited() throws Exception {
        LinkService links = links();
        links.create("https://example.com", "demo");
        Api api = new Api(links, 0, null);
        try {
            int refused = 0;
            for (int i = 0; i < 2 * RateLimiter.PER_MINUTE + 1; i++) {
                assertEquals(301, send(api, "GET", "/demo", ""));
                refused += send(api, "POST", "/api/links", "{\"url\":\"https://example.com\"}") == 429 ? 1 : 0;
            }
            assertTrue(refused > 0);
        } finally {
            api.stop();
        }
    }

    private static int send(Api api, String method, String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + path))
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
