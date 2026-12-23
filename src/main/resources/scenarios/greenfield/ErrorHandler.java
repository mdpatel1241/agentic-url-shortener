package shortener;

import com.fasterxml.jackson.core.JsonProcessingException;
import java.io.UncheckedIOException;
import java.util.Map;

/** The one place that turns exceptions into JSON errors. In Spring this would be a @RestControllerAdvice. */
class ErrorHandler {
    record ApiError(int status, String error, String message, String path) {
    }

    private static final Map<Integer, String> NAMES = Map.of(400, "Bad Request", 401, "Unauthorized", 404, "Not Found",
            409, "Conflict", 410, "Gone", 422, "Unprocessable Content", 429, "Too Many Requests",
            500, "Internal Server Error", 503, "Service Unavailable");

    static ApiError handle(Exception e, String path) {
        if (e instanceof LinkException known) {
            return error(known.status, known.getMessage(), path);
        }
        if (e instanceof JsonProcessingException) {
            return error(400, "the body must be valid JSON", path);
        }
        e.printStackTrace(); // the details are for the log, not for the client
        return e instanceof UncheckedIOException
                ? error(503, "the link could not be saved, please try again later", path)
                : error(500, "something went wrong, please try again", path);
    }

    private static ApiError error(int status, String message, String path) {
        return new ApiError(status, NAMES.get(status), message, path);
    }
}
