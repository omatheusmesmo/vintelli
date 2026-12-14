package dev.omatheusmesmo.vintelli.tui.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The ranges Extend Selection walks through when no language server answers, innermost first: the word at the caret,
 * then for each enclosing bracket pair its contents and its owner (the call name with its brackets, or the brackets
 * alone), then the line and the whole document. Brackets count only where the highlighter reads code.
 */
final class SelectionFallback {

    private SelectionFallback() {
    }

    static List<SelectionCursor> around(List<String> lines, BraceMatcher.CodeCheck code, int row, int column) {
        List<SelectionCursor> ranges = new ArrayList<>();
        if (row < 0 || row >= lines.size()) {
            return ranges;
        }
        String text = lines.get(row);
        int caret = Math.clamp(column, 0, text.length());
        word(text, row, caret).ifPresent(ranges::add);
        for (BraceMatcher.BracePair pair : BraceMatcher.enclosing(lines, code, row, caret)) {
            ranges.add(contents(pair));
            ranges.add(owner(lines.get(pair.row()), pair));
        }
        ranges.add(new SelectionCursor(row, 0, row, text.length()));
        int last = lines.size() - 1;
        ranges.add(new SelectionCursor(0, 0, last, lines.get(last).length()));
        return ranges;
    }

    private static Optional<SelectionCursor> word(String text, int row, int caret) {
        int start = caret;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) {
            start--;
        }
        int end = caret;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) {
            end++;
        }
        return start == end ? Optional.empty() : Optional.of(new SelectionCursor(row, start, row, end));
    }

    private static SelectionCursor contents(BraceMatcher.BracePair pair) {
        return new SelectionCursor(pair.row(), pair.column() + 1, pair.matchRow(), pair.matchColumn());
    }

    private static SelectionCursor owner(String opening, BraceMatcher.BracePair pair) {
        int start = pair.column();
        while (start > 0 && Character.isJavaIdentifierPart(opening.charAt(start - 1))) {
            start--;
        }
        return new SelectionCursor(pair.row(), start, pair.matchRow(), pair.matchColumn() + 1);
    }
}
