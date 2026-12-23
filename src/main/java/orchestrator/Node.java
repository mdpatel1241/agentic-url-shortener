package orchestrator;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/** One step in the graph: what it waits for, what it does and which gates it has to pass. */
public class Node {
    /** Does the work and returns the result as text. Feedback is null unless the step was sent back. */
    public interface Step {
        String run(String feedback) throws Exception;
    }

    /** Returns a problem, or null if everything is fine. */
    public interface Gate {
        String check(String output) throws Exception;
    }

    /** Applies a result and returns how to undo it. */
    public interface Change {
        Runnable apply(String output) throws Exception;
    }

    final String id;
    final Step step;
    final List<String> after;
    Step fallback;
    Gate entry = output -> null;
    Gate exit = output -> null;
    Change change;
    Consumer<String> next = output -> { };
    Duration timeout = Duration.ofMinutes(5);

    public Node(String id, Step step, String... after) {
        this.id = id;
        this.step = step;
        this.after = List.of(after);
    }

    public Node fallback(Step step) {
        fallback = step;
        return this;
    }

    public Node entry(Gate gate) {
        entry = gate;
        return this;
    }

    public Node exit(Gate gate) {
        exit = gate;
        return this;
    }

    public Node change(Change change) {
        this.change = change;
        return this;
    }

    /** Runs after success, for example to add the nodes that were planned. */
    public Node next(Consumer<String> next) {
        this.next = next;
        return this;
    }

    public Node timeout(Duration timeout) {
        this.timeout = timeout;
        return this;
    }
}
