package dev.omatheusmesmo.vintelli.tui.editor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * The walk of Extend Selection over one document: the ranges that enclose the caret, innermost first, and the
 * selections the walk replaced. The walk stays live only while the selection is the one its last step left, so a
 * caret move or an edit drops it, and the next press asks for the ranges again.
 */
final class SelectionExpansion {

    private final Deque<SelectionCursor> replaced = new ArrayDeque<>();
    private List<SelectionCursor> ranges;
    private SelectionCursor last;

    /**
     * Drops the walk when the selection is not the one the last step left.
     *
     * @param current the selection now
     * @return true when the walk holds its ranges
     */
    boolean live(SelectionCursor current) {
        if (ranges != null && !current.equals(last)) {
            clear();
        }
        return ranges != null;
    }

    void start(List<SelectionCursor> enclosing, SelectionCursor current) {
        clear();
        ranges = List.copyOf(enclosing);
        last = current;
    }

    /**
     * @return the first range, innermost first, that strictly encloses the selection, the next step outward
     */
    Optional<SelectionCursor> enclosing(SelectionCursor current) {
        return ranges.stream().filter(range -> encloses(range, current) && !encloses(current, range)).findFirst();
    }

    void push(SelectionCursor current) {
        replaced.push(current);
    }

    Optional<SelectionCursor> pop() {
        return replaced.isEmpty() ? Optional.empty() : Optional.of(replaced.pop());
    }

    void moved(SelectionCursor selection) {
        last = selection;
    }

    void clear() {
        ranges = null;
        last = null;
        replaced.clear();
    }

    private static boolean encloses(SelectionCursor outer, SelectionCursor inner) {
        return compare(outer.startRow(), outer.startCol(), inner.startRow(), inner.startCol()) <= 0
                && compare(inner.endRow(), inner.endCol(), outer.endRow(), outer.endCol()) <= 0;
    }

    private static int compare(int row, int column, int otherRow, int otherColumn) {
        return row == otherRow ? Integer.compare(column, otherColumn) : Integer.compare(row, otherRow);
    }
}
