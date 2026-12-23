package orchestrator;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

/** The person who answers questions and approves the design and the release. */
public interface Human {
    /** Written to the audit log with every approval. */
    String name();

    /** Returns the answer, or an empty text to accept the default. */
    String answer(String question);

    /** Returns one of the choices, for example "approve", "reject: why" or "limit=5". */
    String review(String gate, String material, String choices);

    /** Uses the decisions written in scenario.json. Without a decision the answer is no. */
    static Human scripted(Map<String, List<String>> decisions) {
        Map<String, Integer> used = new HashMap<>();
        return new Human() {
            @Override
            public String name() {
                return "scripted reviewer";
            }

            @Override
            public String answer(String question) {
                return "";
            }

            @Override
            public String review(String gate, String material, String choices) {
                List<String> list = decisions.getOrDefault(gate, List.of());
                int index = used.merge(gate, 1, Integer::sum) - 1;
                return index < list.size() ? list.get(index) : "reject: no decision was recorded";
            }
        };
    }

    /** Asks at the terminal. */
    static Human console() {
        Scanner in = new Scanner(System.in);
        return new Human() {
            @Override
            public String name() {
                return System.getProperty("user.name");
            }

            @Override
            public String answer(String question) {
                System.out.print("\n" + question + "\n> ");
                if (!in.hasNextLine()) {
                    throw new Engine.Stop("there was no input");
                }
                return in.nextLine().strip();
            }

            @Override
            public String review(String gate, String material, String choices) {
                return answer(material + "\n" + gate + " [" + choices + "]");
            }
        };
    }
}
