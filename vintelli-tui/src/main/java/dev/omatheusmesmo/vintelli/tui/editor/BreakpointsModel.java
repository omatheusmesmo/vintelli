package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.tui.OverlayKey;
import dev.omatheusmesmo.vintelli.tui.OverlayRegion;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * State of the View Breakpoints popup: the breakpoints of the project it was opened with, and the selected row. Enter
 * and a click confirm a row, which closes the popup; Space and Delete ask the editor to change the row and keep the
 * popup open over the refreshed list; Escape closes it. The rows are a snapshot that the editor replaces after each
 * change, so the popup always shows the store the gutter and an active session use.
 */
public final class BreakpointsModel {

    /** What the editor does with the row a key or a click chose. */
    public enum Action { OPEN, REMOVE, TOGGLE }

    /**
     * One breakpoint as the popup lists it.
     *
     * @param file the source file
     * @param relativePath the file relative to the project, as the row shows it
     * @param line zero based line the breakpoint marks
     * @param text the source line, empty when the file cannot be read
     * @param breakpoint the breakpoint with its condition, adapter state and enabled flag
     */
    public record Row(Path file, String relativePath, int line, String text, DebugCapability.SourceBreakpoint breakpoint) {

        /** The state the row shows: disabled, or the adapter verdict of a breakpoint that is sent to it. */
        public String stateLabel() {
            if (!breakpoint.enabled()) {
                return "disabled";
            }
            return switch (breakpoint.state()) {
                case VERIFIED -> "verified";
                case REJECTED -> "rejected";
                case PENDING -> "pending";
            };
        }
    }

    /** The change or the jump the overlay asks the editor to make for one row. */
    public record Command(Action action, Row row) {
    }

    /** What the overlay draws: the rows, the selected index and the window of rows that is visible. */
    public record View(List<Row> rows, int selected, int firstVisible, int visibleRows) {
    }

    private List<Row> rows = List.of();
    private int selected;
    private int firstVisible;
    private int visibleRows = 1;
    private boolean open;
    private OverlayRegion panel = OverlayRegion.EMPTY;
    private OverlayRegion inner = OverlayRegion.EMPTY;

    public synchronized void open(List<Row> entries) {
        rows = List.copyOf(entries);
        selected = 0;
        firstVisible = 0;
        open = true;
    }

    /** Replaces the rows after a change; the selection keeps its index while the list still has that row. */
    public synchronized void refresh(List<Row> entries) {
        rows = List.copyOf(entries);
        selected = Math.clamp(selected, 0, Math.max(0, rows.size() - 1));
        keepSelectionVisible();
    }

    public synchronized void close() {
        open = false;
        panel = OverlayRegion.EMPTY;
        inner = OverlayRegion.EMPTY;
    }

    public synchronized boolean isOpen() {
        return open;
    }

    public synchronized View view() {
        return new View(rows, selected, firstVisible, visibleRows);
    }

    public synchronized Optional<Row> selectedRow() {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(Math.clamp(selected, 0, rows.size() - 1)));
    }

    /**
     * Handles one navigation key of the open popup.
     *
     * @return the row Enter confirmed, which also closed the popup; empty for every other key
     */
    public synchronized Optional<Row> press(OverlayKey key) {
        if (!open) {
            return Optional.empty();
        }
        switch (key) {
            case ESCAPE -> close();
            case ENTER -> {
                return confirm();
            }
            case UP -> move(-1);
            case DOWN -> move(1);
            case PAGE_UP -> move(-visibleRows);
            case PAGE_DOWN -> move(visibleRows);
            default -> {
            }
        }
        return Optional.empty();
    }

    /**
     * Handles pointer input: a click outside the popup closes it, a click on a row confirms that row, and the wheel
     * moves the selection.
     *
     * @return the row the click confirmed, which also closed the popup; empty otherwise
     */
    public synchronized Optional<Row> pointer(int x, int y, boolean click, int scroll) {
        if (!open) {
            return Optional.empty();
        }
        if (click && !panel.contains(x, y)) {
            close();
            return Optional.empty();
        }
        if (!panel.contains(x, y)) {
            return Optional.empty();
        }
        if (scroll != 0) {
            move(scroll);
            return Optional.empty();
        }
        if (!click || !inner.contains(x, y)) {
            return Optional.empty();
        }
        int index = firstVisible + (y - inner.y());
        if (index < 0 || index >= rows.size()) {
            return Optional.empty();
        }
        selected = index;
        return confirm();
    }

    /** Records the placed panel and its inner area, for hit testing and for the number of rows that fit. */
    public synchronized void layout(OverlayRegion placed, OverlayRegion innerArea) {
        panel = placed;
        inner = innerArea;
        visibleRows = Math.max(1, innerArea.height());
        keepSelectionVisible();
    }

    private Optional<Row> confirm() {
        Optional<Row> row = selectedRow();
        row.ifPresent(chosen -> close());
        return row;
    }

    private void move(int step) {
        if (rows.isEmpty()) {
            return;
        }
        selected = Math.clamp(selected + step, 0, rows.size() - 1);
        keepSelectionVisible();
    }

    private void keepSelectionVisible() {
        if (selected < firstVisible) {
            firstVisible = selected;
        } else if (selected >= firstVisible + visibleRows) {
            firstVisible = selected - visibleRows + 1;
        }
        firstVisible = Math.clamp(firstVisible, 0, Math.max(0, rows.size() - visibleRows));
    }
}
