package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.tui.OverlayKey;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * State of the Bookmarks popup: the snapshot of bookmarks it was opened with, the filter text, the selected row and
 * the description being edited. Typing filters the rows; Enter returns the selected bookmark to open, Delete returns
 * it to remove, and F2 edits its description until Enter saves it or Escape cancels.
 */
public final class BookmarksModel {

    public enum Command { OPEN, REMOVE, DESCRIBE }

    /** One bookmark: its file, zero-based line, mnemonic, description, the location text and the source line. */
    public record Row(Path file, int line, String mnemonic, String description, String location, String source) {

        boolean matches(String query) {
            String needle = query.toLowerCase(Locale.ROOT);
            return location.toLowerCase(Locale.ROOT).contains(needle) || source.toLowerCase(Locale.ROOT).contains(needle)
                    || description.toLowerCase(Locale.ROOT).contains(needle)
                    || mnemonic.toLowerCase(Locale.ROOT).contains(needle);
        }
    }

    /** What the popup asks the editor to do: the command, the bookmark it applies to and the text it carries. */
    public record Choice(Command command, Row row, String text) {
    }

    /** What the overlay draws: the filter, the description being edited, the selected index and the visible rows. */
    public record View(String query, boolean describing, String description, int selected, List<Row> rows) {
    }

    private List<Row> entries = List.of();
    private String query = "";
    private String description = "";
    private boolean describing;
    private int selected;
    private boolean open;

    public synchronized void open(List<Row> rows) {
        entries = List.copyOf(rows);
        query = "";
        description = "";
        describing = false;
        selected = 0;
        open = true;
    }

    /** Replaces the rows after an edit of the bookmarks, keeping the filter and the open state. */
    public synchronized void replaceRows(List<Row> rows) {
        entries = List.copyOf(rows);
        selected = clampedSelection(visible());
    }

    public synchronized void close() {
        open = false;
        describing = false;
    }

    public synchronized boolean isOpen() {
        return open;
    }

    /** Routes a key to the popup and returns the choice Enter confirms, or empty when the key confirms none. */
    public synchronized Optional<Choice> press(OverlayKey key, int codePoint) {
        if (!open) {
            return Optional.empty();
        }
        if (describing) {
            return pressDescription(key, codePoint);
        }
        switch (key) {
            case ESCAPE -> close();
            case ENTER -> {
                Optional<Row> chosen = selectedRow();
                if (chosen.isPresent()) {
                    close();
                    return Optional.of(new Choice(Command.OPEN, chosen.get(), ""));
                }
            }
            case UP -> move(-1);
            case DOWN -> move(1);
            case BACKSPACE -> {
                query = dropLast(query);
                selected = 0;
            }
            case TEXT -> {
                query = append(query, codePoint);
                selected = 0;
            }
            default -> {
            }
        }
        return Optional.empty();
    }

    /** Starts editing the description of the selected bookmark; nothing happens when no bookmark is selected. */
    public synchronized void startDescription() {
        selectedRow().ifPresent(row -> {
            describing = true;
            description = row.description();
        });
    }

    /** Returns the selected bookmark to remove; empty while a description is edited or nothing is selected. */
    public synchronized Optional<Choice> remove() {
        if (!open || describing) {
            return Optional.empty();
        }
        return selectedRow().map(row -> new Choice(Command.REMOVE, row, ""));
    }

    public synchronized View view() {
        List<Row> rows = visible();
        return new View(query, describing, description, clampedSelection(rows), rows);
    }

    private Optional<Choice> pressDescription(OverlayKey key, int codePoint) {
        switch (key) {
            case ESCAPE -> describing = false;
            case ENTER -> {
                describing = false;
                return selectedRow().map(row -> new Choice(Command.DESCRIBE, row, description));
            }
            case BACKSPACE -> description = dropLast(description);
            case TEXT -> description = append(description, codePoint);
            default -> {
            }
        }
        return Optional.empty();
    }

    private void move(int delta) {
        List<Row> rows = visible();
        selected = Math.clamp(clampedSelection(rows) + delta, 0, Math.max(0, rows.size() - 1));
    }

    private Optional<Row> selectedRow() {
        List<Row> rows = visible();
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(clampedSelection(rows)));
    }

    private int clampedSelection(List<Row> rows) {
        return Math.clamp(selected, 0, Math.max(0, rows.size() - 1));
    }

    private List<Row> visible() {
        return entries.stream()
                .filter(row -> query.isEmpty() || row.matches(query))
                .toList();
    }

    private static String append(String text, int codePoint) {
        return Character.isValidCodePoint(codePoint) && !Character.isISOControl(codePoint)
                ? text + Character.toString(codePoint) : text;
    }

    private static String dropLast(String text) {
        return text.isEmpty() ? text : text.substring(0, text.offsetByCodePoints(text.length(), -1));
    }
}
