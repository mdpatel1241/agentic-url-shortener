package shortener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinkServiceTest {
    @TempDir
    Path folder;
    private Path file;
    private LinkService links;

    @BeforeEach
    void start() throws Exception {
        file = folder.resolve("links.jsonl");
        links = new LinkService(file, Clock.systemUTC());
    }

    @Test
    void testRestart() throws Exception {
        links.create("https://example.com/a", "first");
        links.create("https://example.com/b", "second");
        links.follow("first");
        links.delete("second");
        Files.writeString(file, "{\"create\":{\"co", StandardOpenOption.APPEND);
        for (int i = 0; i < 2; i++) {
            links = new LinkService(file, Clock.systemUTC());
            links.follow("first");
        }
        assertEquals(3, links.clicksPerDay("first").values().iterator().next());
        assertEquals(404, assertThrows(LinkException.class, () -> links.get("second")).status);
    }

    @Test
    void testInvalidInput() {
        links.create("https://example.com", "used");
        Map.of("example.com", 400, "ftp://example.com", 400, "https://", 400, "https://a.example/\r\nx", 400,
                "https://other.example", 409).forEach((url, status) ->
                assertEquals(status, assertThrows(LinkException.class, () -> links.create(url, "used")).status, url));
        assertThrows(LinkException.class, () -> links.create("https://example.com", "a/b"));
    }

    @Test
    void testUniqueCodes() throws Exception {
        Set<String> numbers = new HashSet<>();
        for (int i = 0; i < 1500; i++) {
            if (i == 1200) {
                links = new LinkService(file, Clock.systemUTC()); // restart in the middle of a range
            }
            String code = links.create("https://example.com", null).code();
            assertEquals(7, code.length());
            numbers.add(code.substring(0, 5)); // the part without the random characters
        }
        assertEquals(1500, numbers.size());
    }
}
