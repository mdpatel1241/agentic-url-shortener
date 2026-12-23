package orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OrchestratorTest {
    @TempDir
    Path folder;
    private Engine engine;
    private final List<String> log = new ArrayList<>();

    @BeforeEach
    void start() throws Exception {
        engine = new Engine(new AuditLog(folder.resolve("audit.jsonl")), folder.resolve("STOP"));
    }

    // ----- whole scenarios: these compile the service and run its tests

    @Test
    void testAllScenarios() throws Exception {
        for (String scenario : Main.SCENARIOS) {
            assertNull(Main.run(scenario, folder, false, false));
            assertTrue(AuditLog.isIntact(folder.resolve(scenario + "-audit.jsonl")));
        }
        String audit = Files.readString(folder.resolve("brownfield-audit.jsonl"));
        assertTrue(audit.contains("rolled back") && audit.contains("Approved by scripted reviewer"));
        assertTrue(Files.readString(folder.resolve("ambiguous-report.md")).contains("**30** (changed by the reviewer)"));
        assertEquals(new Workspace(Path.of("output/url-shortener")).files(), new Workspace(folder.resolve("url-shortener")).files());
    }

    @Test
    void testRejectedRelease() throws Exception {
        Main.run("greenfield", folder, false, false);
        String before = new Workspace(folder.resolve("url-shortener")).hash();
        Human human = Human.scripted(Map.of("approve-design", List.of("approve"), "approve-release", List.of("reject: not today")));
        assertTrue(Main.run("brownfield", "Add a lifetime", folder, human, false).contains("not today"));
        assertEquals(before, new Workspace(folder.resolve("url-shortener")).hash());
    }

    @Test
    void testInvalidAnswers() throws Exception {
        Main.run("greenfield", folder, false, false);
        Main.run("brownfield", folder, false, false);
        List<String> answers = new ArrayList<>(List.of("rubbish", "0", "1; static { }", "5"));
        List<String> decisions = new ArrayList<>(List.of("yes maybe", "limit=abc", "limit=7", "approve", "approve"));
        Human human = new Human() {
            @Override
            public String name() {
                return "tester";
            }

            @Override
            public String answer(String question) {
                return answers.remove(0);
            }

            @Override
            public String review(String gate, String material, String choices) {
                return decisions.remove(0);
            }
        };
        assertNull(Main.run("ambiguous", "Make it safer", folder, human, false));
        assertEquals(List.of(), answers);
        assertTrue(new Workspace(folder.resolve("url-shortener")).read("src/main/java/shortener/RateLimiter.java")
                .contains("PER_MINUTE = 7;"));
    }

    @Test
    void testUnknownRequirement() throws Exception {
        assertTrue(Main.run("own", "Add a dark mode", folder, Human.scripted(Map.of()), false).contains("no recorded answer"));
    }

    // ----- engine

    @Test
    void testParallelSteps() throws Exception {
        CountDownLatch bothRunning = new CountDownLatch(2);
        Node.Step meet = f -> {
            bothRunning.countDown();
            bothRunning.await();
            return "ok";
        };
        engine.add(new Node("a", meet).timeout(Duration.ofSeconds(5)));
        engine.add(new Node("b", meet).timeout(Duration.ofSeconds(5)));
        engine.add(new Node("join", f -> engine.output("a") + engine.output("b"), "a", "b"));
        assertNull(engine.run());
        assertEquals("okok", engine.output("join"));
    }

    @Test
    void testRetryAndFallback() throws Exception {
        engine.add(new Node("a", f -> {
            log.add("try");
            throw new IllegalStateException("broken");
        }).fallback(f -> "from fallback"));
        assertNull(engine.run());
        assertEquals(List.of("try", "try"), log);
        assertEquals("from fallback", engine.output("a"));
    }

    @Test
    void testRollbackOrder() throws Exception {
        engine.add(new Node("a", f -> "").change(o -> () -> log.add("undo a")));
        engine.add(new Node("b", f -> "", "a").change(o -> () -> log.add("undo b")));
        engine.add(new Node("c", f -> "", "b").exit(o -> "bad result"));
        assertEquals("c failed: bad result", engine.run());
        assertEquals(List.of("undo b", "undo a"), log);
    }

    @Test
    void testReworkLimit() throws Exception {
        engine.add(new Node("other", f -> "" + log.add("other")));
        engine.add(new Node("code:a", f -> "" + log.add("code " + f)));
        engine.add(new Node("test", f -> {
            throw new Engine.Rework("code", "test failed");
        }, "code:a", "other"));
        assertEquals("sent back to code too often: test failed", engine.run());
        assertEquals(1, log.stream().filter("other"::equals).count());
        assertEquals(2, log.stream().filter("code test failed"::equals).count());
    }

    @Test
    void testTimeout() throws Exception {
        engine.add(new Node("slow", f -> {
            Thread.sleep(500);
            return "late";
        }).timeout(Duration.ofMillis(50)).change(o -> () -> log.add("applied")));
        assertNotNull(engine.run());
        assertNull(engine.output("slow"));
        assertEquals(List.of(), log);
    }

    @Test
    void testStopFile() throws Exception {
        Files.writeString(folder.resolve("STOP"), "");
        engine.add(new Node("a", f -> "" + log.add("ran")));
        assertEquals("STOP file found", engine.run());
        assertEquals(List.of(), log);
    }

    // ----- safety

    @Test
    void testAuditLog() throws Exception {
        engine.add(new Node("a", f -> "ok"));
        engine.run();
        Path file = folder.resolve("audit.jsonl");
        assertTrue(AuditLog.isIntact(file));
        Files.writeString(file, Files.readString(file).replace("attempt 1", "attempt 9"));
        assertFalse(AuditLog.isIntact(file));
    }

    @Test
    void testPolicy() {
        String file = "src/main/java/shortener/A.java";
        assertNull(Policy.check(file, null, "import java.util.List;\nclass A {}"));
        assertNotNull(Policy.check("../pom.xml", null, ""));
        assertNotNull(Policy.check(file, null, "new ProcessBuilder(\"sh\")"));
        assertNotNull(Policy.check(file, null, "import org.unknown.Library;"));
        assertNotNull(Policy.check(file, null, "String key = \"AKIAABCDEFGHIJKLMNOP\";"));
        assertNotNull(Policy.check("src/test/java/shortener/ATest.java", "@Test @Test", "@Test"));
    }

    /** Uses a local stand-in. No real model is called. */
    @Test
    void testModelClient() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            log.add(new String(exchange.getRequestBody().readAllBytes()));
            byte[] reply = "{\"choices\":[{\"message\":{\"content\":\"```java\\nclass A {}\\n```\"}}]}".getBytes();
            exchange.sendResponseHeaders(200, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        try {
            Agent agent = Agent.model("http://127.0.0.1:" + server.getAddress().getPort(), "key", "some-model");
            assertEquals("class A {}\n", agent.answer("A.java", "Write A", "it was empty"));
            assertTrue(log.get(0).contains("Write A") && log.get(0).contains("it was empty"));
        } finally {
            server.stop(0);
        }
    }
}
