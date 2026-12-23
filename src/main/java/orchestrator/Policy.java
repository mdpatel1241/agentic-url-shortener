package orchestrator;

import java.util.Map;
import java.util.regex.Pattern;

/** Rules that no agent may break. They catch common mistakes and are not a full security scan. */
public class Policy {
    private static final String ALLOWED_FILES = "src/(main|test)/java/shortener/\\w+\\.java|openapi\\.yaml";
    private static final Pattern TEST = Pattern.compile("@Test\\b");
    private static final Map<String, Pattern> FORBIDDEN = Map.of(
            "starts a process", Pattern.compile("ProcessBuilder|getRuntime\\(\\)\\.exec"),
            "contains a secret", Pattern.compile("AKIA[0-9A-Z]{16}|PRIVATE KEY|sk-[A-Za-z0-9_-]{20}"),
            "disables a test", Pattern.compile("@Disabled"),
            "uses a library that is not approved", Pattern.compile("(?m)^import (static )?+"
                    + "(?!java\\.|shortener\\.|org\\.junit\\.jupiter\\.|com\\.sun\\.net\\.httpserver\\.|com\\.fasterxml\\.jackson\\.)"));

    /** Returns the first problem, or null. The old content is null for a new file. */
    public static String check(String path, String old, String content) {
        if (!path.matches(ALLOWED_FILES)) {
            return path + " is outside the folders agents may change";
        }
        for (Map.Entry<String, Pattern> rule : FORBIDDEN.entrySet()) {
            if (rule.getValue().matcher(content).find()) {
                return path + " " + rule.getKey();
            }
        }
        if (old != null && TEST.matcher(content).results().count() < TEST.matcher(old).results().count()) {
            return path + " removes tests";
        }
        return null;
    }
}
