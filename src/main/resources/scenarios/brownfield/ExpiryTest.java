package shortener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExpiryTest {
    @TempDir
    Path folder;

    private LinkService at(String time) throws Exception {
        return new LinkService(folder.resolve("links.jsonl"), Clock.fixed(Instant.parse(time), ZoneOffset.UTC));
    }

    @Test
    void testExpiry() throws Exception {
        at("2026-01-01T00:00:00Z").create("https://example.com", "short", 60L);
        assertEquals("https://example.com", at("2026-01-01T00:00:59.999Z").follow("short"));
        LinkService later = at("2026-01-01T00:01:00Z");
        assertEquals(410, assertThrows(LinkException.class, () -> later.follow("short")).status);
        assertEquals(1, later.clicksPerDay("short").get("2026-01-01"));
    }

    @Test
    void testInvalidTtl() throws Exception {
        LinkService links = at("2026-01-01T00:00:00Z");
        assertThrows(LinkException.class, () -> links.create("https://example.com", null, 0L));
        assertThrows(LinkException.class, () -> links.create("https://example.com", null, Long.MAX_VALUE));
    }

    @Test
    void testOldData() throws Exception {
        Files.writeString(folder.resolve("links.jsonl"),
                "{\"create\":{\"code\":\"old\",\"url\":\"https://example.com\",\"createdAt\":1}}\n");
        assertEquals("https://example.com", at("2036-01-01T00:00:00Z").follow("old"));
    }
}
