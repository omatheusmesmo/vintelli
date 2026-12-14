package dev.omatheusmesmo.vintelli.tui;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import dev.omatheusmesmo.vintelli.tui.keymap.ConfigDirectory;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Saves the watch expressions of one project, and whether the user allowed them to run, outside the checkout.
 * A file that is unreadable, too large or holds an invalid expression loads as the entries that are still valid.
 */
@Singleton
public final class DebugWatchStore {

    private static final long MAX_FILE_BYTES = 262_144;

    record State(List<String> expressions, boolean consented, boolean enabled) {

        static final State EMPTY = new State(List.of(), false, false);

        State {
            expressions = List.copyOf(expressions);
        }
    }

    private final Path file;

    @Inject
    public DebugWatchStore(@ConfigProperty(name = "vintelli.local.project-root", defaultValue = ".") String project,
            @ConfigProperty(name = "vintelli.config.dir") Optional<String> config) {
        this(ConfigDirectory.configRoot(config.orElseGet(ConfigDirectory::sharedConfigDir),
                System.getenv("XDG_CONFIG_HOME"), System.getenv("APPDATA"), System.getProperty("user.home")),
                Path.of(project));
    }

    public DebugWatchStore(Path configRoot, Path project) {
        file = configRoot == null ? null : configRoot.resolve("vintelli/debug-watches")
                .resolve(projectKey(canonical(project)) + ".properties");
    }

    /** A store that keeps nothing between runs, for embedding without a config directory. */
    static DebugWatchStore unsaved() {
        return new DebugWatchStore((Path) null, (Path) null);
    }

    State load() {
        if (file == null || !Files.isRegularFile(file)) {
            return State.EMPTY;
        }
        try {
            if (Files.size(file) > MAX_FILE_BYTES) {
                return State.EMPTY;
            }
            Properties values = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                values.load(reader);
            }
            return read(values);
        } catch (IOException | IllegalArgumentException invalid) {
            return State.EMPTY;
        }
    }

    void save(State state) throws IOException {
        if (file == null) {
            return;
        }
        Properties values = new Properties();
        values.setProperty("consented", Boolean.toString(state.consented()));
        values.setProperty("enabled", Boolean.toString(state.enabled()));
        values.setProperty("watch.count", Integer.toString(state.expressions().size()));
        for (int index = 0; index < state.expressions().size(); index++) {
            values.setProperty("watch." + index, state.expressions().get(index));
        }
        writeAtomically(values);
    }

    private static State read(Properties values) {
        int count = Math.clamp(number(values.getProperty("watch.count")), 0, DebugWatches.MAX_WATCHES);
        List<String> expressions = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            DebugWatches.checkedExpression(values.getProperty("watch." + index))
                    .ifPresent(expressions::add);
        }
        boolean consented = Boolean.parseBoolean(values.getProperty("consented"));
        return new State(expressions, consented, consented && Boolean.parseBoolean(values.getProperty("enabled")));
    }

    private static int number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private void writeAtomically(Properties values) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "debug-watches-", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                values.store(writer, "Vintelli debug watches");
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Path canonical(Path project) {
        try {
            return project.toRealPath();
        } catch (IOException unavailable) {
            return project.toAbsolutePath().normalize();
        }
    }

    private static String projectKey(Path project) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(project.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by Java", impossible);
        }
    }
}
