package shortener;

/** A short link. Times are milliseconds since 1970. Without expiresAt (null) the link never expires. */
public record Link(String code, String url, long createdAt, Long expiresAt) {
    boolean expired(long now) {
        return expiresAt != null && now >= expiresAt;
    }
}
