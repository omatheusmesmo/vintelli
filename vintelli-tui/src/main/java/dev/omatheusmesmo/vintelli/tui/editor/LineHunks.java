package dev.omatheusmesmo.vintelli.tui.editor;

import com.github.difflib.DiffUtils;
import com.github.difflib.patch.AbstractDelta;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The line changes between the {@code HEAD} text of a file and its buffer. Lines are split the way the editor document
 * splits its text, so a row of a {@link Hunk} is a row of the document. A deletion has no buffer row of its own: it is
 * marked on the row that follows it, or on the last row when the deletion is at the end of the file.
 */
public final class LineHunks {

    public enum Kind { ADDED, MODIFIED, DELETED }

    /**
     * One run of changed lines. {@code firstRow} is its first buffer row and {@code rowCount} the number of buffer rows
     * it spans, 0 for a deletion. {@code oldLines} are the {@code HEAD} lines the change replaces.
     */
    public record Hunk(Kind kind, int firstRow, int rowCount, List<String> oldLines) {

        public Hunk {
            oldLines = List.copyOf(oldLines);
        }

        /** The row that carries the change mark: the first row, or the row a deletion sits above. */
        public int markRow(int lastRow) {
            return rowCount == 0 ? Math.min(firstRow, lastRow) : firstRow;
        }

        public boolean covers(int row, int lastRow) {
            return rowCount == 0 ? row == markRow(lastRow) : row >= firstRow && row < firstRow + rowCount;
        }
    }

    private LineHunks() {
    }

    /** The lines of a text as the editor document holds them: the text split on {@code \n}, an empty text is one line. */
    public static List<String> lines(String text) {
        return List.of(text.replace("\r\n", "\n").split("\n", -1));
    }

    /**
     * @param head the lines of the {@code HEAD} text, empty for a file that has none
     * @param buffer the lines of the buffer
     * @return the hunks in buffer order, none for unchanged text
     */
    public static List<Hunk> between(List<String> head, List<String> buffer) {
        List<Hunk> hunks = new ArrayList<>();
        for (AbstractDelta<String> delta : DiffUtils.diff(head, buffer).getDeltas()) {
            int position = delta.getTarget().getPosition();
            int size = delta.getTarget().size();
            switch (delta.getType()) {
                case INSERT -> hunks.add(new Hunk(Kind.ADDED, position, size, List.of()));
                case CHANGE -> hunks.add(new Hunk(Kind.MODIFIED, position, size, delta.getSource().getLines()));
                case DELETE -> hunks.add(new Hunk(Kind.DELETED, position, 0, delta.getSource().getLines()));
                case EQUAL -> {
                }
            }
        }
        return List.copyOf(hunks);
    }

    /**
     * @return the text with the hunk undone: its buffer rows replaced by the {@code HEAD} lines it stands for
     */
    public static String revert(String text, Hunk hunk) {
        List<String> buffer = lines(text);
        List<String> reverted = new ArrayList<>(buffer.subList(0, hunk.firstRow()));
        reverted.addAll(hunk.oldLines());
        reverted.addAll(buffer.subList(hunk.firstRow() + hunk.rowCount(), buffer.size()));
        return String.join("\n", reverted);
    }

    /** @return the index of the first hunk that covers {@code row}, or -1 when the row is unchanged */
    public static int covering(List<Hunk> hunks, int row, int lastRow) {
        for (int index = 0; index < hunks.size(); index++) {
            if (hunks.get(index).covers(row, lastRow)) {
                return index;
            }
        }
        return -1;
    }

    /**
     * @param step 1 for the next change below {@code row}, -1 for the previous one above it; the search wraps around
     * @return the index of the hunk to go to, or -1 when there are no hunks
     */
    public static int neighbour(List<Hunk> hunks, int row, int step, int lastRow) {
        if (hunks.isEmpty()) {
            return -1;
        }
        if (step > 0) {
            for (int index = 0; index < hunks.size(); index++) {
                if (hunks.get(index).markRow(lastRow) > row) {
                    return index;
                }
            }
            return 0;
        }
        for (int index = hunks.size() - 1; index >= 0; index--) {
            if (hunks.get(index).markRow(lastRow) < row) {
                return index;
            }
        }
        return hunks.size() - 1;
    }

    /** @return the rows that carry a change mark, for the marker bar of the editor */
    public static Set<Integer> markedRows(List<Hunk> hunks, int lastRow) {
        Set<Integer> rows = new HashSet<>();
        for (Hunk hunk : hunks) {
            if (hunk.rowCount() == 0) {
                rows.add(hunk.markRow(lastRow));
            }
            for (int row = hunk.firstRow(); row < hunk.firstRow() + hunk.rowCount() && row <= lastRow; row++) {
                rows.add(row);
            }
        }
        return rows;
    }
}
