package dev.omatheusmesmo.vintelli.tui.editor;

/**
 * A foldable region of document rows {@code [start, end]}. Folded, it is one row: the first {@code head} columns of
 * the start row, the placeholder, and the end row from column {@code tailStart}.
 *
 * @param kind what the region holds
 * @param start first document row, which stays visible
 * @param end last document row
 * @param head columns of the start row shown before the placeholder
 * @param placeholder text that stands for the hidden content
 * @param tailStart first column of the end row shown after the placeholder
 */
record FoldRegion(Kind kind, int start, int end, int head, String placeholder, int tailStart) {

    enum Kind {
        BLOCK, COMMENT, IMPORTS
    }

    /** Whether a document position is out of sight while the region is folded. */
    boolean hides(int row, int column) {
        if (row < start || row > end) {
            return false;
        }
        if (row == start) {
            return kind != Kind.BLOCK || column > head;
        }
        return row < end || column < tailStart;
    }

    FoldRegion shifted(int rows) {
        return new FoldRegion(kind, start + rows, end + rows, head, placeholder, tailStart);
    }
}
