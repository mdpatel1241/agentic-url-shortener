package orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** The delivery graph: which step does what, in which order and behind which gates. */
public class Workflow {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ROUTE = Pattern.compile("route\\(\"([A-Z]+) ([^\"]+)\"");
    private static final Pattern EDIT = Pattern.compile("<<<<<<<\\n(.*?)=======\\n(.*?)>>>>>>>\\n", Pattern.DOTALL);

    private final Engine engine;
    private final String requirement;
    private final Agent agent;
    private final Agent fallback;
    private final Human human;
    private final Workspace workspace;
    private final Path build;
    private final Path release;
    private final Map<String, String> answers = new LinkedHashMap<>();
    private final Map<String, String> decidedBy = new LinkedHashMap<>();

    /** The fallback agent may be null. */
    public Workflow(Engine engine, String requirement, Agent agent, Agent fallback, Human human, Workspace workspace,
            Path build, Path release) {
        this.engine = engine;
        this.requirement = requirement;
        this.agent = agent;
        this.fallback = fallback;
        this.human = human;
        this.workspace = workspace;
        this.build = build;
        this.release = release;
        engine.add(agentNode("requirements", "requirements.json", this::requirementsPrompt)
                .entry(o -> requirement.isBlank() ? "the requirement is empty" : null)
                .exit(o -> JSON.readTree(o).path("criteria").isEmpty() ? "no acceptance criteria" : null));
        engine.add(new Node("clarify", f -> clarify(), "requirements").timeout(Main.HUMAN_TIME));
        engine.add(new Node("impact", f -> impact(), "requirements"));
        engine.add(agentNode("plan", "plan.json", this::planPrompt, "requirements", "clarify", "impact")
                .exit(o -> JSON.readTree(o).path("tasks").isEmpty() ? "no tasks" : null).next(this::addPlannedNodes));
        engine.add(new Node("design", f -> design(), "plan"));
        engine.add(new Node("approve-design", f -> review("approve-design", engine.output("design")), "design")
                .timeout(Main.HUMAN_TIME));
    }

    /** One node per planned task. Tasks that do not depend on each other run in parallel. */
    private void addPlannedNodes(String plan) {
        List<String> codeNodes = new ArrayList<>();
        for (JsonNode task : json(plan).path("tasks")) {
            String file = task.path("file").asText();
            List<String> after = new ArrayList<>(List.of("approve-design"));
            task.path("after").forEach(id -> after.add("code:" + id.asText()));
            String name = file.substring(file.lastIndexOf('/') + 1);
            Node node = agentNode("code:" + task.path("id").asText(), name, () -> codePrompt(task), after.toArray(String[]::new))
                    .exit(answer -> checkCode(file, answer))
                    .change(answer -> workspace.write(file, merge(file, answer)));
            engine.add(node);
            codeNodes.add(node.id);
        }
        String[] code = codeNodes.toArray(String[]::new);
        engine.add(new Node("test", f -> test(), code));
        engine.add(new Node("security", f -> security(), code));
        engine.add(new Node("contract", f -> contract(), code));
        engine.add(new Node("document", f -> changelog(), code).change(o -> workspace.write("CHANGELOG.md", o)));
        engine.add(new Node("readiness", f -> readiness(), "test", "security", "contract", "document"));
        engine.add(new Node("approve-release", f -> review("approve-release", releaseMaterial()), "readiness")
                .timeout(Main.HUMAN_TIME));
        engine.add(new Node("release", f -> "Released source " + workspace.hash(), "approve-release")
                .entry(o -> engine.output("test").contains(sourceHash()) ? null : "the source changed after the tests")
                .change(o -> {
                    workspace.copyTo(release);
                    return () -> { }; // last step, so nothing after it can fail
                }));
    }

    private interface Prompt {
        String text() throws Exception;
    }

    private Node agentNode(String id, String task, Prompt prompt, String... after) {
        Node node = new Node(id, feedback -> agent.answer(task, prompt.text(), feedback), after);
        return fallback == null ? node : node.fallback(feedback -> fallback.answer(task, prompt.text(), feedback));
    }

    // ----- understanding and design

    /** Asks a person about everything that is unclear, until the answer is allowed. Enter accepts the default. */
    private String clarify() {
        StringBuilder out = new StringBuilder();
        for (JsonNode question : questions()) {
            String key = question.path("key").asText();
            String text = question.path("question").asText();
            String standard = question.path("default").asText();
            if (!answers.containsKey(key)) {
                String given = human.answer(text + " [" + hint(question) + ", or Enter for " + standard + "]");
                while (!given.isEmpty() && !isAllowed(question, given)) {
                    given = human.answer("\"" + given + "\" is not possible. Please enter " + hint(question) + ".");
                }
                answers.put(key, given.isEmpty() ? standard : given);
                decidedBy.put(key, given.isEmpty() ? "assumption" : "answered by a person");
            }
            out.append("- ").append(text).append(" **").append(answers.get(key)).append("** (").append(decidedBy.get(key)).append(")\n");
        }
        json(engine.output("requirements")).path("assumptions").forEach(a -> out.append("- Assumption: ").append(a.asText()).append('\n'));
        return out.toString();
    }

    private JsonNode questions() {
        return json(engine.output("requirements")).path("questions");
    }

    private static String hint(JsonNode question) {
        return question.path("hint").asText("a short text");
    }

    /** Answers can end up in source code, so special characters are never allowed. */
    private static boolean isAllowed(JsonNode question, String answer) {
        return answer.matches("[\\w ,.-]{1,100}") && answer.matches(question.path("allowed").asText(".*"));
    }

    /** Finds the existing classes that use the changed ones, directly or indirectly. */
    private String impact() throws IOException {
        Map<String, String> classes = new LinkedHashMap<>();
        workspace.files().forEach((path, text) -> {
            if (path.startsWith("src/main/")) {
                classes.put(path.replaceAll(".*/|\\.java", ""), text);
            }
        });
        TreeSet<String> affected = new TreeSet<>();
        json(engine.output("requirements")).path("concepts").forEach(c -> affected.add(c.asText()));
        affected.retainAll(classes.keySet());
        for (int size = -1; size != affected.size(); ) {
            size = affected.size();
            classes.forEach((name, text) -> {
                if (List.copyOf(affected).stream().anyMatch(a -> text.matches("(?s).*\\b" + a + "\\b.*"))) {
                    affected.add(name);
                }
            });
        }
        StringBuilder out = new StringBuilder(classes.isEmpty() ? "- There is no existing code.\n" : "");
        for (String name : affected) {
            List<String> routes = ROUTE.matcher(classes.get(name)).results().map(m -> m.group(1) + " " + m.group(2)).toList();
            out.append("- `").append(name).append("`").append(routes.isEmpty() ? "" : ", endpoints " + routes)
                    .append(classes.get(name).contains("Files.write") ? ", stored data must stay readable" : "").append('\n');
        }
        return out.toString();
    }

    private String design() {
        JsonNode understood = json(engine.output("requirements"));
        JsonNode plan = json(engine.output("plan"));
        StringBuilder out = new StringBuilder("## Design\n\nProblem: " + understood.path("problem").asText()
                + "\n\n### Open questions\n\n" + engine.output("clarify")
                + "\n### Affected code\n\n" + engine.output("impact") + "\n### Decisions\n\n");
        plan.path("decisions").forEach(d -> out.append("- ").append(d.asText()).append('\n'));
        out.append("\n### Tasks\n\n| Task | What | After |\n|---|---|---|\n");
        plan.path("tasks").forEach(t -> out.append("| ").append(t.path("id").asText()).append(" | ")
                .append(t.path("title").asText()).append(" | ").append(t.path("after").toString().replaceAll("[\\[\\]\"]", "")).append(" |\n"));
        out.append("\n### Risks\n\n");
        understood.path("risks").forEach(r -> out.append("- ").append(r.asText()).append('\n'));
        return out.toString();
    }

    /** "limit=5" changes the answer to a question, and only the steps that depend on it run again. */
    private String review(String gate, String material) {
        StringBuilder choices = new StringBuilder("approve, reject");
        questions().forEach(q -> choices.append(", ").append(q.path("key").asText()).append("=<").append(hint(q)).append(">"));
        String decision = human.review(gate, material, choices.toString());
        while (true) {
            String note = decision.replaceFirst("^(reject|revise):?\\s*", "");
            if (decision.equals("approve")) {
                return "Approved by " + human.name() + ", content " + AuditLog.hash(material);
            } else if (decision.startsWith("reject")) {
                throw new Engine.Stop("rejected by " + human.name() + (note.isEmpty() ? "" : ": " + note));
            } else if (decision.startsWith("revise")) { // a new requirement, which needs a language model
                answers.clear();
                throw new Engine.Revision("requirements", note);
            }
            String[] pair = decision.split("\\s*=\\s*", 2);
            for (JsonNode question : questions()) {
                if (pair.length == 2 && pair[0].equals(question.path("key").asText()) && isAllowed(question, pair[1])) {
                    answers.put(pair[0], pair[1]);
                    decidedBy.put(pair[0], "changed by the reviewer");
                    throw new Engine.Revision("clarify", decision);
                }
            }
            decision = human.review(gate, "\"" + decision + "\" is not possible here.", choices.toString());
        }
    }

    // ----- code

    /** An answer is either a complete file or a list of edits to the existing file. */
    private String merge(String file, String answer) throws IOException {
        for (Map.Entry<String, String> entry : answers.entrySet()) {
            answer = answer.replace("{{" + entry.getKey() + "}}", entry.getValue());
        }
        if (!answer.startsWith("<<<<<<<")) {
            return answer;
        }
        String[] content = {workspace.read(file)};
        EDIT.matcher(answer).results().forEach(edit -> {
            if (content[0] == null || !content[0].contains(edit.group(1))) {
                throw new IllegalArgumentException("this text is not in " + file + ": " + edit.group(1));
            }
            content[0] = content[0].replace(edit.group(1), edit.group(2));
        });
        return content[0];
    }

    private String checkCode(String file, String answer) throws IOException {
        String old = workspace.read(file);
        String name = file.replaceAll(".*/|\\.java", "");
        if (old != null && file.startsWith("src/main/") && !engine.output("impact").contains("`" + name + "`")) {
            return name + " was not expected to change";
        }
        String problem = Policy.check(file, old, merge(file, answer));
        if (problem != null) {
            throw new Engine.Stop("policy: " + problem);
        }
        return null;
    }

    // ----- validation and release

    private String test() throws IOException, InterruptedException {
        List<String> results = TestRunner.run(workspace.root, build);
        List<String> failed = results.stream().filter(r -> r.startsWith("FAIL")).toList();
        if (!failed.isEmpty() || results.isEmpty()) {
            throw new Engine.Rework("code", failed.isEmpty() ? "there are no tests" : String.join("\n", failed));
        }
        return results.size() + " tests passed, source " + sourceHash() + "\n\n" + String.join("\n", results) + "\n";
    }

    private String sourceHash() throws IOException {
        Map<String, String> files = workspace.files();
        files.remove("CHANGELOG.md");
        return AuditLog.hash(files.toString());
    }

    private String security() throws IOException {
        for (Map.Entry<String, String> file : workspace.files().entrySet()) {
            String problem = file.getKey().equals("CHANGELOG.md") ? null : Policy.check(file.getKey(), null, file.getValue());
            if (problem != null) {
                throw new Engine.Stop("policy: " + problem);
            }
        }
        return "All files follow the policy.";
    }

    /** Every endpoint in the code has to be in the API description. */
    private String contract() throws IOException {
        String api = workspace.files().getOrDefault("openapi.yaml", "");
        for (String source : workspace.files().values()) {
            ROUTE.matcher(source).results().forEach(route -> {
                if (!api.matches("(?s).*\\n  \\Q" + route.group(2) + "\\E:\\n(    .*\\n)*?    " + route.group(1).toLowerCase() + ":.*")) {
                    throw new Engine.Rework("code", "openapi.yaml does not describe " + route.group(1) + " " + route.group(2));
                }
            });
        }
        return "openapi.yaml describes every endpoint.";
    }

    private String changelog() throws IOException {
        String old = workspace.read("CHANGELOG.md");
        StringBuilder out = new StringBuilder(old == null ? "# Changelog\n" : old);
        out.append("\n## ").append(json(engine.output("requirements")).path("problem").asText()).append("\n\n");
        json(engine.output("requirements")).path("criteria").forEach(c -> out.append("- ").append(c.path("text").asText()).append('\n'));
        return out.toString();
    }

    /** Every acceptance criterion needs a test that passed. */
    private String readiness() {
        List<String> passed = engine.output("test").lines().toList();
        StringBuilder out = new StringBuilder("## Release readiness\n\n" + passed.get(0) + ". " + engine.output("security") + " "
                + engine.output("contract") + "\n\n| Criterion | Passed test |\n|---|---|\n");
        for (JsonNode criterion : json(engine.output("requirements")).path("criteria")) {
            String test = criterion.path("test").asText();
            if (!passed.contains("PASS " + test)) {
                throw new Engine.Rework("code", "no passed test " + test + " for: " + criterion.path("text").asText());
            }
            out.append("| ").append(criterion.path("text").asText()).append(" | `").append(test).append("` |\n");
        }
        return out.toString();
    }

    private String releaseMaterial() {
        StringBuilder out = new StringBuilder(engine.output("readiness"));
        out.append("\nChanged files, to read in ").append(workspace.root).append(":\n");
        for (JsonNode task : json(engine.output("plan")).path("tasks")) {
            out.append("- ").append(task.path("file").asText()).append(" (").append(task.path("title").asText()).append(")\n");
        }
        return out.toString();
    }

    // ----- prompts, used only with a language model

    private String requirementsPrompt() throws IOException {
        return "Analyse this requirement for a Java 21 service. Answer only with JSON: {\"problem\": \"one sentence\", "
                + "\"concepts\": [\"existing classes that must change\"], \"questions\": [{\"key\": \"word\", \"question\": "
                + "\"what is unclear\", \"hint\": \"what can be entered\", \"allowed\": \"regex\", \"default\": \"...\"}], "
                + "\"assumptions\": [\"...\"], \"criteria\": [{\"text\": \"...\", \"test\": "
                + "\"TestClass#method\"}], \"risks\": [\"...\"]}\nRequirement: " + requirement + "\n" + workspace.files();
    }

    private String planPrompt() throws IOException {
        return "Plan this change. One task per file, with tests and openapi.yaml. Answer only with JSON: {\"decisions\": [\"...\"], "
                + "\"tasks\": [{\"id\": \"word\", \"title\": \"...\", \"after\": [\"task id\"], \"file\": "
                + "\"src/main/java/shortener/X.java\"}]}\n" + engine.output("requirements") + answers + workspace.files();
    }

    private String codePrompt(JsonNode task) throws IOException {
        return "Write the complete new content of " + task.path("file").asText() + " and nothing else. Use only the JDK, "
                + "Jackson and JUnit 5. Declare endpoints as route(\"GET /path\", handler).\nTask: "
                + task.path("title").asText() + "\nRequirement: " + engine.output("requirements") + "\nPlan: "
                + engine.output("plan") + "\nAnswers: " + answers + "\nCode: " + workspace.files();
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
