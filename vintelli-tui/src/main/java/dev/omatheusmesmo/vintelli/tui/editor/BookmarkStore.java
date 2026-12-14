package dev.omatheusmesmo.vintelli.tui.editor;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

/**
 * Project scoped bookmarks, kept beside the breakpoints and outside the checkout. A bookmark is stored by its path
 * relative to the project, so the file moves with the project root; a bookmark outside the project is not saved.
 */
final class BookmarkStore {

    private static final int MAX_BOOKMARKS = 10_000;

    private final Path file;

    BookmarkStore(Path file) {
        this.file = file;
    }

    List<Bookmark> load(Path project) throws IOException {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        Path root = project.toRealPath();
        if (!root.toString().equals(properties.getProperty("project"))) {
            return List.of();
        }
        int count = Math.clamp(parse(properties.getProperty("count")), 0, MAX_BOOKMARKS);
        List<Bookmark> bookmarks = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            String prefix = "bookmark." + index + ".";
            Path target = inside(root, properties.getProperty(prefix + "file"));
            int line = parse(properties.getProperty(prefix + "line"));
            if (target != null && line >= 0) {
                bookmarks.add(new Bookmark(target, line, properties.getProperty(prefix + "mnemonic"),
                        properties.getProperty(prefix + "description")));
            }
        }
        return List.copyOf(bookmarks);
    }

    void save(Path project, List<Bookmark> bookmarks) throws IOException {
        Path root = project.toRealPath();
        List<Bookmark> saved = bookmarks.stream()
                .map(bookmark -> contained(root, bookmark))
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing((Bookmark bookmark) -> bookmark.file().toString())
                        .thenComparingInt(Bookmark::line))
                .toList();
        Properties properties = new Properties();
        properties.setProperty("project", root.toString());
        properties.setProperty("count", Integer.toString(saved.size()));
        for (int index = 0; index < saved.size(); index++) {
            Bookmark bookmark = saved.get(index);
            String prefix = "bookmark." + index + ".";
            properties.setProperty(prefix + "file", root.relativize(bookmark.file()).toString());
            properties.setProperty(prefix + "line", Integer.toString(bookmark.line()));
            properties.setProperty(prefix + "mnemonic", bookmark.mnemonic());
            properties.setProperty(prefix + "description", bookmark.description());
        }
        BreakpointStore.writeAtomically(file, properties, "Vintelli bookmarks");
    }

    /**
     * The bookmarks of one file after an edit: each keeps its text and moves with the line shift, and a bookmark on a
     * removed line is dropped. The result is a new map; the given one is left as it was.
     */
    static NavigableMap<Integer, Bookmark> shifted(NavigableMap<Integer, Bookmark> bookmarks, LineShift shift) {
        NavigableMap<Integer, Bookmark> moved = new TreeMap<>();
        bookmarks.forEach((line, bookmark) -> {
            int target = shift.map(line);
            if (target >= 0) {
                moved.put(target, new Bookmark(bookmark.file(), target, bookmark.mnemonic(), bookmark.description()));
            }
        });
        return moved;
    }

    private static Optional<Bookmark> contained(Path root, Bookmark bookmark) {
        try {
            Path file = BreakpointStore.safeAbsolutePath(root, bookmark.file());
            return file == null ? Optional.empty()
                    : Optional.of(new Bookmark(file, bookmark.line(), bookmark.mnemonic(), bookmark.description()));
        } catch (IOException unresolvable) {
            return Optional.empty();
        }
    }

    private static Path inside(Path root, String relative) {
        if (relative == null || relative.isBlank()) {
            return null;
        }
        try {
            if (Path.of(relative).isAbsolute()) {
                return null;
            }
            Path candidate = root.resolve(relative).normalize();
            return candidate.startsWith(root) && !candidate.equals(root) ? candidate : null;
        } catch (InvalidPathException invalid) {
            return null;
        }
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value == null ? "0" : value);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }
}
