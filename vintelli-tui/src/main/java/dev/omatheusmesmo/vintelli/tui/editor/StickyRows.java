package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.tamboui.style.Style;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * The rows of the sticky block: each pinned header with the gutter of the body (blank marker and line number), its
 * highlighted text from the horizontal scroll column, and the row style painted across the full width. The last row
 * also takes the border style, which underlines it as the bottom edge of the block.
 */
final class StickyRows {

    private StickyRows() {
    }

    static Text of(EditorDocument document, List<DocumentSymbol> headers, int width, int gutterWidth, Style number,
            Style row, Style border) {
        List<Line> lines = new ArrayList<>(headers.size());
        for (int index = 0; index < headers.size(); index++) {
            boolean last = index == headers.size() - 1;
            Style style = last ? row.patch(border) : row;
            lines.add(line(document, headers.get(index).selectionStartLine(), width, gutterWidth, number, style));
        }
        return Text.from(lines);
    }

    private static Line line(EditorDocument document, int documentRow, int width, int gutterWidth, Style number,
            Style style) {
        String digits = Integer.toString(documentRow + 1);
        List<Span> spans = new ArrayList<>();
        spans.add(Span.raw("  "));
        spans.add(Span.styled(" ".repeat(Math.max(0, gutterWidth - 4 - digits.length())) + digits, number));
        spans.add(Span.raw("  "));
        spans.addAll(code(document, documentRow));
        int used = spans.stream().mapToInt(Span::width).sum();
        spans.add(Span.raw(" ".repeat(Math.max(0, width - used))));
        return Line.from(spans).patchStyle(style);
    }

    private static List<Span> code(EditorDocument document, int documentRow) {
        String text = document.documentLine(documentRow);
        Line highlighted = document.highlighter().lineAt(document.viewRow(documentRow));
        List<Span> spans = highlighted != null && highlighted.rawContent().equals(text)
                ? highlighted.spans()
                : List.of(Span.raw(text));
        return dropColumns(spans, document.scrollCol());
    }

    private static List<Span> dropColumns(List<Span> spans, int columns) {
        List<Span> kept = new ArrayList<>();
        int skip = columns;
        for (Span span : spans) {
            String content = span.content();
            if (skip >= content.length()) {
                skip -= content.length();
            } else {
                kept.add(skip == 0 ? span : Span.styled(content.substring(skip), span.style()));
                skip = 0;
            }
        }
        return kept;
    }
}
