package shortener;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/** The rules for links. Every change is one JSON line in a file, which is read again at startup. */
public class LinkService {
    private static final String LETTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int RANGE = 1000;
    private static final String PUBLIC_NAME = "(?i)([a-z0-9-]+\\.)+[a-z][a-z0-9-]*";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<String, Link> links = new HashMap<>();
    private final Map<String, Map<String, Integer>> clicks = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Path file;
    private final Clock clock;
    private long nextNumber;
    private long rangeEnd;

    public LinkService(Path file, Clock clock) throws IOException {
        this.file = file;
        this.clock = clock;
        String saved = Files.exists(file) ? Files.readString(file) : "";
        String complete = saved.substring(0, saved.lastIndexOf('\n') + 1);
        if (!complete.equals(saved)) {
            Files.writeString(file, complete); // a crash left half a line at the end
        }
        for (String line : complete.lines().toList()) {
            apply(JSON.readTree(line));
        }
    }

    public Link create(String url, String alias) {
        return create(url, alias, null);
    }

    /** Without a lifetime (null) the link never expires. */
    public synchronized Link create(String url, String alias, Long ttlSeconds) {
        require(ttlSeconds == null || ttlSeconds > 0 && ttlSeconds < 1_000_000_000, 400,
                "ttlSeconds must be a whole number from 1 to 999999999");
        require(isWebAddress(url), 400, "url must be a complete http or https address");
        require(URI.create(url).getHost().matches(PUBLIC_NAME), 422, "only public domain names are allowed");
        require(alias == null || alias.matches("[A-Za-z0-9_-]{3,30}") && !alias.equals("health"), 400,
                "alias must have 3 to 30 letters, digits, - or _");
        String code = alias == null ? newCode() : alias;
        require(!links.containsKey(code), 409, "this alias is already used");
        long now = clock.millis();
        save("create", new Link(code, url, now, ttlSeconds == null ? null : now + ttlSeconds * 1000));
        return links.get(code);
    }

    public synchronized Link get(String code) {
        require(links.containsKey(code), 404, "there is no such link");
        return links.get(code);
    }

    /** Returns the address to redirect to and counts the click. */
    public synchronized String follow(String code) {
        Link link = get(code);
        require(!link.expired(clock.millis()), 410, "this link has expired");
        try {
            save("click", Map.of("code", code, "day", LocalDate.now(clock).toString()));
        } catch (UncheckedIOException e) {
            System.err.println("click not counted: " + e.getMessage()); // the visitor still gets the redirect
        }
        return link.url();
    }

    public synchronized void delete(String code) {
        get(code);
        save("delete", Map.of("code", code));
    }

    public synchronized Map<String, Integer> clicksPerDay(String code) {
        get(code);
        return new TreeMap<>(clicks.getOrDefault(code, Map.of()));
    }

    private void save(String type, Object data) {
        JsonNode event = JSON.valueToTree(Map.of(type, data));
        try {
            Files.writeString(file, event + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            apply(event);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void apply(JsonNode event) throws IOException {
        if (event.has("range")) {
            rangeEnd = event.at("/range/end").asLong();
            nextNumber = rangeEnd; // after a restart the rest of an old range is skipped, so no number is used twice
            return;
        }
        String code = event.elements().next().path("code").asText();
        if (event.has("create")) {
            links.put(code, JSON.treeToValue(event.get("create"), Link.class));
        } else if (event.has("click")) {
            clicks.computeIfAbsent(code, c -> new HashMap<>()).merge(event.at("/click/day").asText(), 1, Integer::sum);
        } else {
            links.remove(code);
            clicks.remove(code);
        }
    }

    /**
     * 7 characters: a number in base 62 makes the code unique, and 2 random characters make it hard to guess.
     * Numbers are reserved in ranges, so several servers could create codes without asking each other every time.
     */
    private String newCode() {
        if (nextNumber == rangeEnd) {
            save("range", Map.of("end", rangeEnd + RANGE));
            nextNumber = rangeEnd - RANGE;
        }
        StringBuilder code = new StringBuilder();
        for (long n = nextNumber++, i = 0; i < 5; i++, n /= 62) {
            code.insert(0, LETTERS.charAt((int) (n % 62)));
        }
        random.ints(2, 0, 62).forEach(i -> code.append(LETTERS.charAt(i)));
        return links.containsKey(code.toString()) ? newCode() : code.toString(); // somebody chose it as an alias
    }

    private static boolean isWebAddress(String url) {
        try {
            URI uri = URI.create(url);
            return url.length() <= 2000 && url.matches("(?i)https?://[\\x21-\\x7e]+") && uri.getHost() != null;
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
    }

    private static void require(boolean ok, int status, String message) {
        if (!ok) {
            throw new LinkException(status, message);
        }
    }
}
