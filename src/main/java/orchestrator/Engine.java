package orchestrator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Runs the graph. Steps run in parallel but only return text. This one thread checks the gates,
 * applies changes and decides what happens next, so every change can be undone.
 */
public class Engine {
    /** Sends work back to an earlier node (or to all nodes "target:...") with the reason. */
    public static class Rework extends RuntimeException {
        final String target;

        public Rework(String target, String reason) {
            super(reason);
            this.target = target;
        }
    }

    /** A person asked for a change. This is not counted as a failure. */
    public static class Revision extends Rework {
        public Revision(String target, String reason) {
            super(target, reason);
        }
    }

    /** Ends the run. Everything that was applied is undone. */
    public static class Stop extends RuntimeException {
        public Stop(String reason) {
            super(reason);
        }
    }

    private record Undo(String node, Runnable action) {
    }

    private static final int MAX_ATTEMPTS = 2;
    private static final int MAX_REWORKS = 2;
    private static final Duration MAX_TIME = Duration.ofHours(1);

    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final Map<String, String> outputs = new ConcurrentHashMap<>();
    private final Map<String, Integer> attempts = new HashMap<>();
    private final Map<String, Long> startTimes = new HashMap<>();
    private final Map<String, Integer> reworks = new HashMap<>();
    private final Map<String, String> feedback = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> added = new HashMap<>();
    private final Set<String> running = new HashSet<>();
    private final Deque<Undo> undos = new ArrayDeque<>();
    private final BlockingQueue<Runnable> events = new LinkedBlockingQueue<>();
    private final Metrics metrics = new Metrics();
    private final AuditLog audit;
    private final Path stopFile;
    private Rework rework;
    private String stopReason;

    public Engine(AuditLog audit, Path stopFile) {
        this.audit = audit;
        this.stopFile = stopFile;
    }

    public void add(Node node) {
        nodes.put(node.id, node);
    }

    public String output(String id) {
        return outputs.get(id);
    }

    public Map<String, Object> metrics() {
        return metrics.asMap();
    }

    /** The graph in Mermaid format, which GitHub can draw. */
    public String graph() {
        StringBuilder out = new StringBuilder("flowchart LR\n");
        nodes.values().forEach(n -> n.after.forEach(a -> out.append("  ").append(a.replace(':', '_')).append(" --> ").append(n.id.replace(':', '_')).append('\n')));
        return out.toString();
    }

    /** Returns null on success, otherwise the reason why the run was stopped. */
    public String run() throws InterruptedException {
        long deadline = System.nanoTime() + MAX_TIME.toNanos();
        ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        while (stopReason == null && !outputs.keySet().containsAll(nodes.keySet())) {
            if (Files.exists(stopFile) || System.nanoTime() > deadline) {
                stopReason = Files.exists(stopFile) ? "STOP file found" : "time limit reached";
            } else if (rework == null) {
                List.copyOf(nodes.values()).stream().filter(this::isReady).forEach(node -> start(node, workers));
                if (running.isEmpty() && stopReason == null) {
                    stopReason = "no step can start, check the dependencies";
                }
            } else if (running.isEmpty()) {
                replan();
            }
            Runnable event = events.poll(100, TimeUnit.MILLISECONDS);
            if (event != null) {
                event.run();
            }
        }
        if (stopReason != null) {
            audit.write("stopped", "", stopReason);
            undo(nodes.keySet());
        }
        workers.shutdownNow();
        audit.write("finished", "", metrics.asMap().toString());
        return stopReason;
    }

    private boolean isReady(Node node) {
        return !outputs.containsKey(node.id) && !running.contains(node.id) && outputs.keySet().containsAll(node.after);
    }

    private void start(Node node, ExecutorService workers) {
        String problem = check(node.entry, null);
        if (problem != null) {
            stopReason = node.id + " may not start: " + problem;
            return;
        }
        int attempt = attempts.merge(node.id, 1, Integer::sum);
        Node.Step step = attempt > MAX_ATTEMPTS ? node.fallback : node.step;
        running.add(node.id);
        metrics.started(running.size());
        startTimes.put(node.id, System.currentTimeMillis());
        audit.write("started", node.id, "attempt " + attempt);
        CompletableFuture.supplyAsync(() -> {
            try {
                return step.run(feedback.get(node.id));
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, CompletableFuture.delayedExecutor((attempt - 1) * 300L, TimeUnit.MILLISECONDS, workers))
                .orTimeout(node.timeout.toMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((output, error) -> events.add(() -> finish(node, output, error)));
    }

    private void finish(Node node, String output, Throwable error) {
        running.remove(node.id);
        try {
            if (error != null) {
                throw error instanceof CompletionException ? error.getCause() : error;
            }
            String problem = check(node.exit, output);
            if (problem != null) {
                throw new IllegalStateException(problem);
            }
            if (node.change != null) {
                undos.push(new Undo(node.id, node.change.apply(output)));
            }
            Set<String> before = Set.copyOf(nodes.keySet());
            node.next.accept(output);
            Set<String> newNodes = new HashSet<>(nodes.keySet());
            newNodes.removeAll(before);
            added.put(node.id, newNodes);
        } catch (Throwable e) {
            fail(node, e);
            return;
        }
        Map<String, String> inputs = new TreeMap<>();
        node.after.forEach(id -> inputs.put(id, AuditLog.hash(outputs.get(id))));
        outputs.put(node.id, output);
        attempts.remove(node.id);
        metrics.succeeded(node.id);
        String result = node.id.startsWith("approve") ? output : "output " + AuditLog.hash(output);
        long millis = System.currentTimeMillis() - startTimes.get(node.id);
        audit.write("succeeded", node.id, result + ", inputs " + inputs + ", " + millis + " ms");
    }

    private void fail(Node node, Throwable error) {
        boolean revision = error instanceof Revision;
        audit.write(revision ? "revised" : "failed", node.id, error.getMessage());
        if (revision) {
            metrics.succeeded(node.id);
        } else {
            metrics.failed(node.id);
        }
        if (error instanceof Rework request) {
            rework = rework == null ? request : rework;
        } else if (error instanceof Stop) {
            stopReason = node.id + ": " + error.getMessage();
        } else if (attempts.get(node.id) < MAX_ATTEMPTS + (node.fallback == null ? 0 : 1)) {
            metrics.retries++;
        } else {
            stopReason = node.id + " failed: " + error.getMessage();
        }
    }

    /** Undoes and resets the target and everything that depends on it. All other results are kept. */
    private void replan() {
        String target = rework.target;
        String reason = rework.getMessage();
        boolean revision = rework instanceof Revision;
        rework = null;
        if (!revision && reworks.merge(target, 1, Integer::sum) > MAX_REWORKS) {
            stopReason = "sent back to " + target + " too often: " + reason;
            return;
        }
        Set<String> reset = new HashSet<>();
        for (String id : nodes.keySet()) {
            if (id.equals(target) || id.startsWith(target + ":")) {
                reset.add(id);
                feedback.put(id, reason);
            }
        }
        while (nodes.values().stream().anyMatch(n -> n.after.stream().anyMatch(reset::contains) && reset.add(n.id))) {
            // keep adding the nodes that depend on something that was reset
        }
        audit.write("replanned", target, reason);
        undo(reset);
        for (String id : reset) {
            outputs.remove(id);
            attempts.remove(id);
            nodes.keySet().removeAll(added.getOrDefault(id, Set.of()));
        }
        metrics.reworks++;
    }

    private void undo(Set<String> ids) {
        for (Undo undo : new ArrayList<>(undos)) {
            if (ids.contains(undo.node())) {
                undo.action().run();
                undos.remove(undo);
                metrics.rollbacks++;
                audit.write("rolled back", undo.node(), "");
            }
        }
    }

    private static String check(Node.Gate gate, String output) {
        try {
            return gate.check(output);
        } catch (Rework | Stop e) {
            throw e;
        } catch (Exception e) {
            return e.toString();
        }
    }
}
