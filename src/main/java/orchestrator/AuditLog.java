package orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/** One JSON line per event. Each line contains the hash of the line before it, so edits can be detected. */
public class AuditLog {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path file;
    private String previous = "";

    public AuditLog(Path file) throws IOException {
        this.file = file;
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, "");
    }

    public void write(String event, String node, String detail) {
        String line = JSON.createObjectNode().put("time", Instant.now().toString()).put("event", event)
                .put("node", node).put("detail", detail).put("previous", previous).toString();
        previous = hash(line);
        try {
            Files.writeString(file, line + "\n", StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static boolean isIntact(Path file) throws IOException {
        String expected = "";
        for (String line : Files.readAllLines(file)) {
            JsonNode entry = JSON.readTree(line);
            if (!entry.path("previous").asText().equals(expected)) {
                return false;
            }
            expected = hash(line);
        }
        return true;
    }

    public static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes("UTF-8"));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException | IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
