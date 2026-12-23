package shortener;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/** The HTTP endpoints. */
public class Api {
    private interface Handler {
        void handle(HttpExchange exchange, String code) throws IOException;
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<String, Handler> routes = new LinkedHashMap<>();
    private final RateLimiter limiter = new RateLimiter(Clock.systemUTC());
    private final LinkService links;
    private final String apiKey;
    private final HttpServer server;

    /** Without an API key the service can only be reached from this machine. */
    public Api(LinkService links, int port, String apiKey) throws IOException {
        this.links = links;
        this.apiKey = apiKey;
        route("GET /health", (x, code) -> reply(x, 200, Map.of("status", "up")));
        route("POST /api/links", this::create);
        route("DELETE /api/links/{code}", this::delete);
        route("GET /api/links/{code}/stats", (x, code) -> reply(x, 200, stats(code)));
        route("GET /{code}", this::redirect);
        server = HttpServer.create(apiKey == null
                ? new InetSocketAddress(InetAddress.getLoopbackAddress(), port) : new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        Path file = Path.of(System.getenv().getOrDefault("DATA_FILE", "links.jsonl"));
        new Api(new LinkService(file, Clock.systemUTC()), port, System.getenv("API_KEY"));
        System.out.println("URL shortener is running on http://localhost:" + port);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
    }

    private void route(String route, Handler handler) {
        routes.put(route.replace("{code}", "([A-Za-z0-9_-]+)"), handler);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            String key = exchange.getRequestHeaders().getFirst("X-Api-Key");
            if (request.contains(" /api/") && apiKey != null
                    && (key == null || !MessageDigest.isEqual(key.getBytes(), apiKey.getBytes()))) {
                throw new LinkException(401, "a valid X-Api-Key header is needed");
            }
            for (Map.Entry<String, Handler> route : routes.entrySet()) {
                if (request.matches(route.getKey())) {
                    route.getValue().handle(exchange, request.replaceAll(route.getKey(), route.getKey().contains("(") ? "$1" : ""));
                    return;
                }
            }
            throw new LinkException(404, "there is no such page");
        } catch (RuntimeException | JsonProcessingException e) {
            ErrorHandler.ApiError error = ErrorHandler.handle(e, exchange.getRequestURI().getPath());
            reply(exchange, error.status(), error);
        } finally {
            exchange.close();
        }
    }

    private void create(HttpExchange exchange, String unused) throws IOException {
        if (!limiter.allows(exchange.getRemoteAddress().getAddress().getHostAddress())) {
            exchange.getResponseHeaders().set("Retry-After", "60");
            throw new LinkException(429, "too many links, please wait a minute");
        }
        JsonNode body = JSON.readTree(exchange.getRequestBody().readNBytes(10_000));
        JsonNode ttl = body.path("ttlSeconds");
        if (!ttl.isMissingNode() && !ttl.isNull() && !ttl.canConvertToExactIntegral()) {
            throw new LinkException(400, "ttlSeconds must be a whole number");
        }
        Link link = links.create(body.path("url").asText(), body.path("alias").asText(null),
                ttl.isNumber() ? ttl.asLong() : null);
        reply(exchange, 201, Map.of("shortUrl", "http://" + exchange.getRequestHeaders().getFirst("Host") + "/" + link.code(),
                "link", link));
    }

    private void delete(HttpExchange exchange, String code) throws IOException {
        links.delete(code);
        exchange.sendResponseHeaders(204, -1);
    }

    private Map<String, Object> stats(String code) {
        Map<String, Integer> perDay = links.clicksPerDay(code);
        return Map.of("total", perDay.values().stream().mapToInt(n -> n).sum(), "perDay", perDay);
    }

    private void redirect(HttpExchange exchange, String code) throws IOException {
        exchange.getResponseHeaders().set("Location", links.follow(code));
        exchange.getResponseHeaders().set("Cache-Control", "no-store"); // otherwise browsers skip us and clicks are not counted
        exchange.sendResponseHeaders(301, -1);
    }

    private static void reply(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
