package orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Does one task and answers with text. The answer is only a proposal until the gates accept it. */
public interface Agent {
    /** Feedback is null unless an earlier answer was sent back. */
    String answer(String task, String prompt, String feedback) throws Exception;

    /** Replays answers from resources/scenarios, so a run needs no network and is repeatable. */
    static Agent recorded(String scenario) {
        return (task, prompt, feedback) -> {
            if (feedback != null && task.equals("requirements.json")) {
                throw new Engine.Stop("recorded answers cannot handle a new requirement, use --model: " + feedback);
            }
            String fixed = feedback == null ? null : resource(scenario + "/" + task + ".fixed");
            String answer = fixed != null ? fixed : resource(scenario + "/" + task);
            if (answer == null) {
                throw new Engine.Stop("there is no recorded answer for this, use --model");
            }
            return answer;
        };
    }

    /** Asks a language model through a chat completions API. */
    static Agent model(String url, String key, String model) {
        ObjectMapper json = new ObjectMapper();
        HttpClient client = HttpClient.newHttpClient();
        return (task, prompt, feedback) -> {
            var body = json.createObjectNode().put("model", model);
            body.putArray("messages").addObject().put("role", "user").put("content",
                    prompt + (feedback == null ? "" : "\nThe last version was sent back. Fix this: " + feedback));
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMinutes(4)).header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode text = json.readTree(response.body()).at("/choices/0/message/content");
            if (response.statusCode() != 200 || !text.isTextual()) {
                throw new IOException("the model API answered with status " + response.statusCode());
            }
            return text.asText().strip().replaceAll("^```\\w*\\n|\\n?```$", "") + "\n";
        };
    }

    static String resource(String name) throws IOException {
        try (InputStream in = Agent.class.getResourceAsStream("/scenarios/" + name)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }
}
