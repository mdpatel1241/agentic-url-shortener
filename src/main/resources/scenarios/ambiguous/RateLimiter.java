package shortener;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/** Allows each client a number of requests per minute. */
class RateLimiter {
    static final int PER_MINUTE = {{limit}};
    private final Map<String, Integer> counts = new HashMap<>();
    private final Clock clock;
    private long minute;

    RateLimiter(Clock clock) {
        this.clock = clock;
    }

    synchronized boolean allows(String client) {
        long now = clock.millis() / 60_000;
        if (now != minute) {
            minute = now;
            counts.clear();
        }
        return counts.merge(client, 1, Integer::sum) <= PER_MINUTE;
    }
}
