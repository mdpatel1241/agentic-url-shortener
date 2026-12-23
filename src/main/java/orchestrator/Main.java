package orchestrator;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Command line. See README.md. */
public class Main {
    static final Duration HUMAN_TIME = Duration.ofHours(1);
    static final List<String> SCENARIOS = List.of("greenfield", "brownfield", "ambiguous");
    private static final String USAGE = """
            all | greenfield | brownfield | ambiguous    run all scenarios, or up to this one
            "any other requirement" --model              run your own requirement on the current service
            serve                                        start the delivered URL shortener
            check-audit <file>                           check that an audit log was not changed
            Options: --interactive (you decide), --model (a language model writes the code)
            """;

    public static void main(String[] args) throws Exception {
        List<String> options = List.of(args);
        String command = args.length == 0 ? "" : args[0];
        boolean ok = true;
        if (command.isEmpty() || command.startsWith("--")) {
            System.out.print(USAGE);
        } else if (command.equals("serve")) {
            serve(Path.of("output"));
        } else if (command.equals("check-audit")) {
            ok = AuditLog.isIntact(Path.of(args[1]));
            System.out.println(ok ? "The audit log is intact." : "The audit log was CHANGED.");
        } else {
            // A scenario changes the result of the one before it, so the earlier ones run first.
            int last = command.equals("all") ? SCENARIOS.size() - 1 : SCENARIOS.indexOf(command);
            for (String name : last < 0 ? List.of(command) : SCENARIOS.subList(0, last + 1)) {
                boolean chosen = name.equals(command) || command.equals("all");
                ok = ok && run(name, Path.of("output"), chosen && options.contains("--interactive"),
                        chosen && options.contains("--model")) == null;
            }
        }
        System.exit(ok ? 0 : 1);
    }

    /** Runs a scenario, or any other text as a requirement. Returns null or the reason why it was stopped. */
    static String run(String name, Path output, boolean interactive, boolean useModel) throws IOException, InterruptedException {
        boolean isScenario = SCENARIOS.contains(name);
        JsonNode scenario = isScenario ? new ObjectMapper().readTree(Agent.resource(name + "/scenario.json")) : null;
        Map<String, List<String>> decisions = isScenario
                ? new ObjectMapper().convertValue(scenario.get("decisions"), new TypeReference<>() { }) : Map.of();
        return run(isScenario ? name : "own", isScenario ? scenario.get("requirement").asText() : name, output,
                interactive || !isScenario ? Human.console() : Human.scripted(decisions), useModel);
    }

    static String run(String name, String requirement, Path output, Human human, boolean useModel)
            throws IOException, InterruptedException {
        Path service = output.resolve("url-shortener");
        Path work = Path.of("target", "work", name);
        Workspace.delete(work);
        if (!name.equals("greenfield")) {
            new Workspace(service).copyTo(work);
        }
        Agent recorded = Agent.recorded(name);
        Agent agent = useModel ? Agent.model(env("MODEL_URL"), env("MODEL_KEY"), env("MODEL_NAME")) : recorded;
        Engine engine = new Engine(new AuditLog(output.resolve(name + "-audit.jsonl")), Path.of("STOP"));
        new Workflow(engine, requirement, agent, useModel ? recorded : null, human, new Workspace(work),
                Path.of("target", "build", name).toAbsolutePath(), service);
        String problem = engine.run();
        Path report = output.resolve(name + "-report.md");
        Files.writeString(report, report(name, requirement, engine, problem));
        System.out.println(name + ": " + (problem == null ? "released" : "STOPPED, " + problem));
        engine.metrics().forEach((key, value) -> System.out.printf("  %-22s %s%n", key, value));
        System.out.println("  report                 " + report);
        return problem;
    }

    private static String report(String name, String requirement, Engine engine, String problem) {
        StringBuilder out = new StringBuilder("# Engineering summary: " + name + "\n\nRequirement: " + requirement
                + "\n\nResult: **" + (problem == null ? "released" : "stopped, " + problem) + "**\n\n");
        for (String step : List.of("design", "readiness")) {
            if (engine.output(step) != null) {
                out.append(engine.output(step)).append('\n');
            }
        }
        out.append("## Steps that ran\n\n```mermaid\n").append(engine.graph()).append("```\n\n## Metrics\n\n| Metric | Value |\n|---|---|\n");
        engine.metrics().forEach((key, value) -> out.append("| ").append(key).append(" | ").append(value).append(" |\n"));
        return out.append("\nLimitations: see README.md. A person still decides about the deployment.\n").toString();
    }

    private static void serve(Path output) throws IOException, InterruptedException {
        Path classes = Path.of("target", "serve").toAbsolutePath();
        TestRunner.compile(output.resolve("url-shortener"), classes);
        TestRunner.java(classes, "shortener.Api").inheritIO().start().waitFor();
    }

    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null) {
            throw new IllegalArgumentException("--model needs the environment variable " + name);
        }
        return value;
    }
}
