<<<<<<<
    private final LinkService links;
=======
    private final RateLimiter limiter = new RateLimiter(Clock.systemUTC());
    private final LinkService links;
>>>>>>>
<<<<<<<
        JsonNode body = JSON.readTree(exchange.getRequestBody().readNBytes(10_000));
=======
        if (!limiter.allows(exchange.getRemoteAddress().getAddress().getHostAddress())) {
            exchange.getResponseHeaders().set("Retry-After", "60");
            throw new LinkException(429, "too many links, please wait a minute");
        }
        JsonNode body = JSON.readTree(exchange.getRequestBody().readNBytes(10_000));
>>>>>>>
