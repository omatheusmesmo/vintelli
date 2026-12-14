package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.ShellEditorPalette;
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
import dev.tamboui.widgets.syntax.SyntaxTheme;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Immediate-mode renderer and keyboard handler for Recent Locations. Each place takes a header line with the file and
 * the method, then the three lines around it, highlighted with {@link EditorSyntaxHighlighter}. Tab toggles the
 * changed places, and Enter returns the selected place.
 */
public final class RecentLocationsOverlay {

    private static final Style SELECTED = Style.create().reversed().bold();
    private static final Style HEADER = Style.create().bold();
    private static final Style DIM = Style.create().dim();
    private static final int ROW_HEIGHT = 4;
    private static final int SNIPPET_LINES = 3;
    private static final int MIN_WIDTH = 8;
    private static final int MIN_HEIGHT = 5;
    private static final int MIN_PANEL_HEIGHT = 5;
    private static final int MAX_WIDTH = 100;
    private static final int MAX_ROWS = 10;

    private final RecentLocationsModel model;
    private final Supplier<ShellEditorPalette> palette;
    private final EditorSyntaxHighlighter highlighter = new EditorSyntaxHighlighter();

    public RecentLocationsOverlay(RecentLocationsModel model, Supplier<ShellEditorPalette> palette) {
        this.model = model;
        this.palette = palette;
    }

    /** @return the confirmed place, or empty when the key was consumed without confirming one */
    public Optional<RecentLocationsModel.Row> handleKey(KeyEvent key) {
        if (Keys.is(key, KeyCode.TAB)) {
            model.toggleChangedOnly();
            return Optional.empty();
        }
        return model.press(OverlayInput.key(key), key.codePoint());
    }

    public void render(Frame frame, Rect area) {
        OverlayRegion bounds = OverlayInput.region(area);
        if (!model.isOpen() || bounds.width() < MIN_WIDTH || bounds.height() < MIN_HEIGHT) {
            return;
        }
        RecentLocationsModel.View view = model.view();
        int width = Math.min(MAX_WIDTH, bounds.width() - 2);
        int shown = Math.max(1, Math.min(view.rows().size(), MAX_ROWS));
        int height = Math.min(bounds.height() - 2, Math.max(MIN_PANEL_HEIGHT, shown * ROW_HEIGHT + 3));
        OverlayRegion panelRegion = new OverlayRegion(bounds.x() + (bounds.width() - width) / 2,
                bounds.y() + (bounds.height() - height) / 2, width, height);
        Rect panel = OverlayInput.rect(panelRegion);
        frame.renderWidget(Clear.INSTANCE, panel);
        frame.renderWidget(Block.builder().title("Recent Locations").borders(Borders.ALL)
                .borderType(BorderType.ROUNDED).build(), panel);
        OverlayRegion inner = panelRegion.inset(1);
        Rect innerArea = OverlayInput.rect(inner);
        List<Line> lines = new ArrayList<>();
        lines.add(Line.from(Span.styled(queryLine(view), HEADER)));
        if (view.rows().isEmpty()) {
            lines.add(Line.from(Span.styled(emptyMessage(view), DIM)));
        } else {
            appendEntries(lines, view, Math.max(0, inner.height() - 1), innerArea.width());
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(), innerArea);
    }

    private static String queryLine(RecentLocationsModel.View view) {
        return "> " + view.query() + (view.changedOnly() ? "   [changed only]" : "");
    }

    private static String emptyMessage(RecentLocationsModel.View view) {
        return view.query().isEmpty() && !view.changedOnly() ? "No recent locations" : "No match";
    }

    private void appendEntries(List<Line> lines, RecentLocationsModel.View view, int rowsHeight, int width) {
        int visible = Math.max(1, rowsHeight / ROW_HEIGHT);
        int first = Math.max(0, view.selected() - visible + 1);
        for (int index = first; index < Math.min(view.rows().size(), first + visible); index++) {
            appendEntry(lines, view.rows().get(index), index == view.selected(), width);
        }
    }

    private void appendEntry(List<Line> lines, RecentLocationsModel.Row row, boolean chosen, int width) {
        String marker = row.changed() ? "* " : "  ";
        lines.add(Line.from(Span.styled(fit(marker + row.header(), width), chosen ? SELECTED : HEADER)));
        List<String> clipped = row.snippet().stream().map(text -> fit(text, width)).toList();
        highlighter.editorPalette(palette.get());
        List<Line> code = highlighter.highlight(String.join("\n", clipped), language(row), Style.EMPTY,
                SyntaxTheme.DEFAULTS);
        for (int index = 0; index < SNIPPET_LINES; index++) {
            lines.add(index < code.size() ? code.get(index) : Line.from(Span.styled("", Style.EMPTY)));
        }
    }

    private static String language(RecentLocationsModel.Row row) {
        return row.file().getFileName().toString().endsWith(".java") ? "java" : "text";
    }

    private static String fit(String value, int width) {
        if (width <= 0) {
            return "";
        }
        return CharWidth.of(value) <= width ? value : CharWidth.substringByWidth(value, width);
    }
}
