package dev.omatheusmesmo.vintelli.mcp;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Points {@code vintelli.local.project-root} at a temporary directory with one file, {@link #FILE}. A pushed
 * highlight opens a real editor tab that the editor session restores per project, so the tests that push one
 * must not share the project of the other test classes.
 */
public final class ScratchProjectResource implements QuarkusTestResourceLifecycleManager {

    static final String FILE = "notes.txt";
    static final String TEXT = "scratch-line-one";

    private Path root;

    @Override
    public Map<String, String> start() {
        try {
            root = Files.createTempDirectory("vintelli-mcp-push").toRealPath();
            Files.writeString(root.resolve(FILE), TEXT + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.of("vintelli.local.project-root", root.toString());
    }

    @Override
    public void stop() {
        if (root == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
