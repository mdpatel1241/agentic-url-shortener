package shortener;

/** An error the client should see, with its HTTP status. */
public class LinkException extends RuntimeException {
    final int status;

    public LinkException(int status, String message) {
        super(message);
        this.status = status;
    }
}
