package dev.omatheusmesmo.vintelli.tui.editor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Row and column arithmetic between a document and its folded view. Only the outermost folded regions take part;
 * a region nested in another one stays folded and shows again when the outer one unfolds. Lookups are binary
 * searches over the folded regions, so a frame costs nothing in proportion to the size of the file.
 */
final class FoldLayout {

    private final FoldRegion[] regions;
    private final int[] starts;
    private final int[] viewStarts;

    /** @param candidates folded regions ordered by start row */
    FoldLayout(Collection<FoldRegion> candidates) {
        List<FoldRegion> outer = new ArrayList<>();
        int covered = -1;
        for (FoldRegion region : candidates) {
            if (region.start() > covered) {
                outer.add(region);
                covered = region.end();
            }
        }
        regions = outer.toArray(FoldRegion[]::new);
        starts = new int[regions.length];
        viewStarts = new int[regions.length];
        int hidden = 0;
        for (int index = 0; index < regions.length; index++) {
            starts[index] = regions[index].start();
            viewStarts[index] = starts[index] - hidden;
            hidden += regions[index].end() - regions[index].start();
        }
    }

    private static int lastAtOrBefore(int[] values, int value) {
        int found = Arrays.binarySearch(values, value);
        return found >= 0 ? found : -found - 2;
    }

    /** The folded region that covers a document row, or null. */
    FoldRegion covering(int documentRow) {
        int index = lastAtOrBefore(starts, documentRow);
        return index >= 0 && documentRow <= regions[index].end() ? regions[index] : null;
    }

    /** The folded region drawn on a view row, or null. */
    FoldRegion at(int viewRow) {
        int index = lastAtOrBefore(viewStarts, viewRow);
        return index >= 0 && viewStarts[index] == viewRow ? regions[index] : null;
    }

    int toView(int documentRow) {
        int index = lastAtOrBefore(starts, documentRow);
        if (index < 0) {
            return documentRow;
        }
        return viewStarts[index] + Math.max(0, documentRow - regions[index].end());
    }

    int toDocument(int viewRow) {
        int index = lastAtOrBefore(viewStarts, viewRow);
        if (index < 0) {
            return viewRow;
        }
        return viewRow == viewStarts[index] ? starts[index] : regions[index].end() + viewRow - viewStarts[index];
    }

    int viewColumn(int documentRow, int column) {
        FoldRegion region = covering(documentRow);
        if (region == null) {
            return column;
        }
        if (documentRow == region.start()) {
            return Math.min(column, region.head());
        }
        if (documentRow == region.end() && column >= region.tailStart()) {
            return region.head() + region.placeholder().length() + column - region.tailStart();
        }
        return region.head();
    }

    /** The document position under a view position, as {@code [row, column]}. */
    int[] documentPoint(int viewRow, int column) {
        FoldRegion region = at(viewRow);
        if (region == null) {
            return new int[] { toDocument(viewRow), column };
        }
        int tailColumn = column - region.head() - region.placeholder().length();
        if (column > region.head() && tailColumn > 0) {
            return new int[] { region.end(), region.tailStart() + tailColumn };
        }
        return new int[] { region.start(), Math.min(column, region.head()) };
    }

    SelectionCursor toView(SelectionCursor selection) {
        return new SelectionCursor(toView(selection.anchorRow()),
                viewColumn(selection.anchorRow(), selection.anchorCol()), toView(selection.cursorRow()),
                viewColumn(selection.cursorRow(), selection.cursorCol()));
    }

    SelectionCursor toDocument(SelectionCursor selection) {
        int[] anchor = documentPoint(selection.anchorRow(), selection.anchorCol());
        int[] cursor = documentPoint(selection.cursorRow(), selection.cursorCol());
        return new SelectionCursor(anchor[0], anchor[1], cursor[0], cursor[1]);
    }

    /** The rows of the folded view of {@code lines}. */
    List<String> view(String[] lines) {
        List<String> shown = new ArrayList<>();
        int next = 0;
        for (FoldRegion region : regions) {
            shown.addAll(Arrays.asList(lines).subList(next, region.start()));
            String first = lines[region.start()];
            String last = lines[region.end()];
            shown.add(first.substring(0, Math.min(region.head(), first.length())) + region.placeholder()
                    + last.substring(Math.min(region.tailStart(), last.length())));
            next = region.end() + 1;
        }
        shown.addAll(Arrays.asList(lines).subList(next, lines.length));
        return shown;
    }
}
