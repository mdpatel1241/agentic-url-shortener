package orchestrator;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClasspathRoots;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/** Compiles the service and runs its tests in a separate process without the parent's environment. */
public class TestRunner {
    private static final int TIME_LIMIT_SECONDS = 120;

    /** Returns lines like "PASS LinkServiceTest#name" or "FAIL LinkServiceTest#name: reason". */
    static List<String> run(Path source, Path build) throws IOException, InterruptedException {
        compile(source, build);
        Path result = build.resolve("tests.txt");
        ProcessBuilder builder = java(build, "orchestrator.TestRunner", build.toString(), result.toString());
        builder.environment().keySet().retainAll(Set.of("SystemRoot", "TEMP", "TMP"));
        Process process = builder.redirectErrorStream(true).redirectOutput(build.resolve("log.txt").toFile()).start();
        if (!process.waitFor(TIME_LIMIT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return List.of("FAIL tests did not finish in time");
        }
        return Files.exists(result) ? Files.readAllLines(result) : List.of("FAIL tests did not start");
    }

    static void compile(Path source, Path build) throws IOException {
        Workspace.delete(build);
        Files.createDirectories(build);
        List<String> args = new ArrayList<>(List.of("--release", "21", "-proc:none", "-d", build.toString(), "-cp", classpath()));
        try (Stream<Path> files = Files.walk(source.resolve("src"))) {
            files.map(Path::toString).filter(name -> name.endsWith(".java")).forEach(args::add);
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        if (ToolProvider.getSystemJavaCompiler().run(null, errors, errors, args.toArray(String[]::new)) != 0) {
            throw new Engine.Rework("code", "does not compile:\n" + errors);
        }
    }

    static ProcessBuilder java(Path classes, String... args) {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classes + System.getProperty("path.separator") + classpath()));
        command.addAll(List.of(args));
        return new ProcessBuilder(command);
    }

    private static String classpath() {
        return System.getProperty("java.class.path");
    }

    /** The separate process: runs all tests in a folder and writes the results to a file. */
    public static void main(String[] args) throws IOException {
        List<String> results = new ArrayList<>();
        var request = LauncherDiscoveryRequestBuilder.request().selectors(selectClasspathRoots(Set.of(Path.of(args[0])))).build();
        LauncherFactory.create().execute(request, new TestExecutionListener() {
            @Override
            public void executionFinished(TestIdentifier test, TestExecutionResult result) {
                boolean passed = result.getStatus() == TestExecutionResult.Status.SUCCESSFUL;
                if (test.isTest() || !passed) {
                    String name = test.getSource().filter(MethodSource.class::isInstance).map(MethodSource.class::cast)
                            .map(m -> m.getClassName().replaceAll(".*\\.", "") + "#" + m.getMethodName())
                            .orElse(test.getDisplayName());
                    String reason = result.getThrowable().map(e -> ": " + e.toString().replace("\n", " ")).orElse("");
                    results.add((passed ? "PASS " : "FAIL ") + name + reason);
                }
            }
        });
        Files.write(Path.of(args[1]), results);
        System.exit(0);
    }
}
