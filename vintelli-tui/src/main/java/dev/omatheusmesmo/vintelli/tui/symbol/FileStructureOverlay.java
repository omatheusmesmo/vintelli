package dev.omatheusmesmo.vintelli.tui.symbol;

import java.util.ArrayList;
import java.util.List;

import dev.omatheusmesmo.vintelli.tui.OverlayInput;
import dev.omatheusmesmo.vintelli.tui.OverlayRegion;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;
import dev.tamboui.widgets.Clear;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.BorderType;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.paragraph.Paragraph;

/**
 * Draws {@link FileStructure}: a centred panel over the editor with the filter and one row per symbol, its kind, its
 * name and its detail, indented by nesting.
 */
public final class FileStructureOverlay {

    private static final Style SELECTED = Style.create().reversed().bold();
    private static final Style DIM = Style.create().dim();
    private static final Style FILTER = Style.create().bold();
    private static final int KIND_WIDTH = 14;
    private static final String SEPARATOR = "  ";
    private static final String INDENT = "  ";
    private static final int MIN_WIDTH = 8;
    private static final int MIN_HEIGHT = 4;
    private static final int MAX_WIDTH = 90;
    private static final int MIN_PANEL_HEIGHT = 5;
    private static final int MAX_PANEL_HEIGHT = 20;

    private final FileStructure model;

    public FileStructureOverlay(FileStructure model) {
        this.model = model;
    }

    public void render(Frame frame, Rect area) {
        if (!model.isOpen() || area.width() < MIN_WIDTH || area.height() < MIN_HEIGHT) {
            return;
        }
        FileStructure.View view = model.view();
        int width = Math.min(MAX_WIDTH, area.width() - 2);
        int height = Math.min(area.height() - 2,
                Math.max(MIN_PANEL_HEIGHT, Math.min(view.rows().size() + 3, MAX_PANEL_HEIGHT)));
        Rect panel = new Rect(area.x() + (area.width() - width) / 2, area.y() + (area.height() - height) / 2,
                width, height);
        frame.renderWidget(Clear.INSTANCE, panel);
        Block block = Block.builder().title("File Structure").borders(Borders.ALL).borderType(BorderType.ROUNDED)
                .build();
        frame.renderWidget(block, panel);
        Rect inner = block.inner(panel);
        OverlayRegion content = OverlayInput.region(inner);
        int visibleRows = Math.max(0, inner.height() - 1);
        int first = model.layout(OverlayInput.region(panel), content, visibleRows);
        List<Line> lines = new ArrayList<>();
        lines.add(Line.from(Span.styled(fit("> " + view.query(), inner.width()), FILTER)));
        if (view.rows().isEmpty()) {
            lines.add(Line.from(Span.styled(fit(emptyMessage(view), inner.width()), DIM)));
        }
        for (int index = first; index < Math.min(view.rows().size(), first + visibleRows); index++) {
            lines.add(rowLine(view.rows().get(index), index == view.selected(), inner.width()));
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(), inner);
    }

    private static String emptyMessage(FileStructure.View view) {
        if (view.error() != null) {
            return view.error();
        }
        if (view.loading()) {
            return "Loading symbols…";
        }
        return view.query().isEmpty() ? "No symbols" : "No matching symbols";
    }

    private static Line rowLine(FileStructure.Row row, boolean chosen, int width) {
        String kind = SymbolKinds.label(row.symbol().kind());
        String head = INDENT.repeat(row.depth()) + kind + " ".repeat(Math.max(0, KIND_WIDTH - kind.length()))
                + SEPARATOR;
        head = fit(head, width);
        int remaining = width - CharWidth.of(head);
        String name = fit(row.symbol().name(), remaining);
        remaining -= CharWidth.of(name);
        String detail = row.symbol().detail().strip();
        String tail = fit(detail.isEmpty() ? "" : SEPARATOR + detail, remaining);
        if (chosen) {
            String padding = " ".repeat(remaining - CharWidth.of(tail));
            return Line.from(Span.styled(head, SELECTED), Span.styled(name, SELECTED),
                    Span.styled(tail + padding, SELECTED));
        }
        return Line.from(Span.styled(head, DIM), Span.raw(name), Span.styled(tail, DIM));
    }

    private static String fit(String value, int width) {
        if (width <= 0) {
            return "";
        }
        return CharWidth.of(value) <= width ? value : CharWidth.substringByWidth(value, width);
    }
}
