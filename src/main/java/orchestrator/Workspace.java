package orchestrator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** The copy of the service that the agents work on. */
public class Workspace {
    final Path root;

    public Workspace(Path root) {
        this.root = root;
    }

    /** All files, as path and content. */
    public Map<String, String> files() throws IOException {
        Map<String, String> files = new TreeMap<>();
        if (Files.exists(root)) {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.filter(Files::isRegularFile).toList()) {
                    files.put(root.relativize(path).toString().replace('\\', '/'), Files.readString(path));
                }
            }
        }
        return files;
    }

    public String read(String path) throws IOException {
        return Files.exists(root.resolve(path)) ? Files.readString(root.resolve(path)) : null;
    }

    /** Writes a file and returns how to undo it. */
    public Runnable write(String path, String content) throws IOException {
        Path file = root.resolve(path);
        String old = read(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return () -> {
            try {
                if (old == null) {
                    Files.delete(file);
                } else {
                    Files.writeString(file, old);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    public String hash() throws IOException {
        return AuditLog.hash(files().toString());
    }

    /** Replaces the target folder with a copy of this workspace. */
    public void copyTo(Path target) throws IOException {
        delete(target);
        Workspace copy = new Workspace(target);
        for (Map.Entry<String, String> file : files().entrySet()) {
            copy.write(file.getKey(), file.getValue());
        }
    }

    static void delete(Path folder) throws IOException {
        if (Files.exists(folder)) {
            try (Stream<Path> paths = Files.walk(folder)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }
}
