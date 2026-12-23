package shortener;

/** A short link. Times are milliseconds since 1970. */
public record Link(String code, String url, long createdAt) {
}
