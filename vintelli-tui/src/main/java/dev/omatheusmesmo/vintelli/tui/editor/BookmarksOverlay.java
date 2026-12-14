package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.tui.Keys;
import dev.omatheusmesmo.vintelli.tui.OverlayInput;
import dev.omatheusmesmo.vintelli.tui.OverlayRegion;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.widgets.Clear;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.BorderType;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.paragraph.Paragraph;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Immediate-mode renderer and keyboard handler for the Bookmarks popup. Each bookmark is one row: its mnemonic, the
 * file and line, the trimmed source line and the description. F2 edits the description of the selected row, Delete
 * removes it, and Enter opens it.
 */
public final class BookmarksOverlay {

    private static final Style SELECTED = Style.create().reversed().bold();
    private static final Style HEADER = Style.create().bold();
    private static final Style DIM = Style.create().dim();
    private static final int MIN_WIDTH = 8;
    private static final int MIN_HEIGHT = 5;
    private static final int MIN_PANEL_HEIGHT = 5;
    private static final int MAX_WIDTH = 100;
    private static final int MAX_ROWS = 12;

    private final BookmarksModel model;

    public BookmarksOverlay(BookmarksModel model) {
        this.model = model;
    }

    /** @return the choice the key confirmed, or empty when the key was consumed without confirming one */
    public Optional<BookmarksModel.Choice> handleKey(KeyEvent key) {
        if (Keys.is(key, KeyCode.F2)) {
            model.startDescription();
            return Optional.empty();
        }
        if (Keys.is(key, KeyCode.DELETE)) {
            return model.remove();
        }
        return model.press(OverlayInput.key(key), key.codePoint());
    }

    public void render(Frame frame, Rect area) {
        OverlayRegion bounds = OverlayInput.region(area);
        if (!model.isOpen() || bounds.width() < MIN_WIDTH || bounds.height() < MIN_HEIGHT) {
            return;
        }
        BookmarksModel.View view = model.view();
        int width = Math.min(MAX_WIDTH, bounds.width() - 2);
        int shown = Math.max(1, Math.min(view.rows().size(), MAX_ROWS));
        int height = Math.min(bounds.height() - 2, Math.max(MIN_PANEL_HEIGHT, shown + 3));
        OverlayRegion panelRegion = new OverlayRegion(bounds.x() + (bounds.width() - width) / 2,
                bounds.y() + (bounds.height() - height) / 2, width, height);
        Rect panel = OverlayInput.rect(panelRegion);
        frame.renderWidget(Clear.INSTANCE, panel);
        frame.renderWidget(Block.builder().title("Bookmarks").borders(Borders.ALL)
                .borderType(BorderType.ROUNDED).build(), panel);
        OverlayRegion inner = panelRegion.inset(1);
        Rect innerArea = OverlayInput.rect(inner);
        List<Line> lines = new ArrayList<>();
        lines.add(Line.from(Span.styled(queryLine(view), HEADER)));
        if (view.rows().isEmpty()) {
            lines.add(Line.from(Span.styled(emptyMessage(view), DIM)));
        } else {
            appendRows(lines, view, Math.max(1, inner.height() - 1), innerArea.width());
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(), innerArea);
    }

    private static String queryLine(BookmarksModel.View view) {
        return view.describing() ? "Description: " + view.description() : "> " + view.query();
    }

    private static String emptyMessage(BookmarksModel.View view) {
        return view.query().isEmpty() && !view.describing() ? "No bookmarks" : "No match";
    }

    private static void appendRows(List<Line> lines, BookmarksModel.View view, int rowsHeight, int width) {
        int first = Math.max(0, view.selected() - rowsHeight + 1);
        for (int index = first; index < Math.min(view.rows().size(), first + rowsHeight); index++) {
            BookmarksModel.Row row = view.rows().get(index);
            lines.add(Line.from(Span.styled(fit(text(row), width), index == view.selected() ? SELECTED : Style.EMPTY)));
        }
    }

    private static String text(BookmarksModel.Row row) {
        String mark = row.mnemonic().isEmpty() ? "  " : row.mnemonic() + " ";
        String description = row.description().isEmpty() ? "" : "  (" + row.description() + ")";
        return mark + row.location() + "  " + row.source() + description;
    }

    private static String fit(String value, int width) {
        if (width <= 0) {
            return "";
        }
        return CharWidth.of(value) <= width ? value : CharWidth.substringByWidth(value, width);
    }
}
