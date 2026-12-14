package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.tui.OverlayKey;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * State of the Recent Locations popup: the snapshot of recent places it was opened with, the filter text, the
 * changed-only switch and the selected row. Typing filters by the header or the snippet text, Tab toggles the changed
 * places only, and Enter returns the selected place for the editor to open.
 */
public final class RecentLocationsModel {

    /** One place: the file and zero-based line, its header and the three lines around it. */
    public record Row(Path file, int line, boolean changed, String header, List<String> snippet) {

        boolean matches(String query) {
            String needle = query.toLowerCase(Locale.ROOT);
            return header.toLowerCase(Locale.ROOT).contains(needle)
                    || snippet.stream().anyMatch(line -> line.toLowerCase(Locale.ROOT).contains(needle));
        }
    }

    /** What the overlay draws: the filter, the switch, the selected index and the rows that pass the filter. */
    public record View(String query, boolean changedOnly, int selected, List<Row> rows) {
    }

    private List<Row> entries = List.of();
    private String query = "";
    private boolean changedOnly;
    private int selected;
    private boolean open;

    public synchronized void open(List<Row> rows) {
        entries = List.copyOf(rows);
        query = "";
        changedOnly = false;
        selected = 0;
        open = true;
    }

    public synchronized void close() {
        open = false;
    }

    public synchronized boolean isOpen() {
        return open;
    }

    /** Routes a key to the popup and returns the place Enter confirms, or empty when the key confirms none. */
    public synchronized Optional<Row> press(OverlayKey key, int codePoint) {
        if (!open) {
            return Optional.empty();
        }
        switch (key) {
            case ESCAPE -> close();
            case ENTER -> {
                Optional<Row> chosen = selectedRow();
                if (chosen.isPresent()) {
                    close();
                    return chosen;
                }
            }
            case UP -> move(-1);
            case DOWN -> move(1);
            case BACKSPACE -> backspace();
            case TEXT -> type(codePoint);
            default -> {
            }
        }
        return Optional.empty();
    }

    public synchronized void toggleChangedOnly() {
        changedOnly = !changedOnly;
        selected = 0;
    }

    public synchronized View view() {
        List<Row> rows = visible();
        return new View(query, changedOnly, clampedSelection(rows), rows);
    }

    private void type(int codePoint) {
        if (Character.isValidCodePoint(codePoint) && !Character.isISOControl(codePoint)) {
            query += Character.toString(codePoint);
            selected = 0;
        }
    }

    private void backspace() {
        if (!query.isEmpty()) {
            int end = query.offsetByCodePoints(query.length(), -1);
            query = query.substring(0, end);
            selected = 0;
        }
    }

    private void move(int delta) {
        List<Row> rows = visible();
        selected = Math.clamp(clampedSelection(rows) + delta, 0, Math.max(0, rows.size() - 1));
    }

    private Optional<Row> selectedRow() {
        List<Row> rows = visible();
        int index = clampedSelection(rows);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(index));
    }

    private int clampedSelection(List<Row> rows) {
        return Math.clamp(selected, 0, Math.max(0, rows.size() - 1));
    }

    private List<Row> visible() {
        return entries.stream()
                .filter(row -> !changedOnly || row.changed())
                .filter(row -> query.isEmpty() || row.matches(query))
                .toList();
    }
}
