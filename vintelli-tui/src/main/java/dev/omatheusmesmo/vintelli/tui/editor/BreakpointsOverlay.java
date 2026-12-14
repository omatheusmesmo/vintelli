package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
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
import java.util.Locale;
import java.util.Optional;

/**
 * Immediate-mode renderer and key handler for the View Breakpoints popup: one line per breakpoint with its state, its
 * file and line, the source line and the condition. Enter opens the selected breakpoint, Space enables or disables it,
 * and Delete removes it; the editor applies the change and refreshes the rows.
 */
public final class BreakpointsOverlay {

    private static final Style SELECTED = Style.create().reversed().bold();
    private static final Style DIM = Style.create().dim();
    private static final int MIN_WIDTH = 8;
    private static final int MIN_HEIGHT = 4;
    private static final int MAX_WIDTH = 110;
    private static final int MAX_ROWS = 10;
    private static final String NONE = "No breakpoints";

    private final BreakpointsModel model;

    public BreakpointsOverlay(BreakpointsModel model) {
        this.model = model;
    }

    /** @return the change or the jump the key asks for, or empty when the key only moves the selection or closes */
    public Optional<BreakpointsModel.Command> handleKey(KeyEvent key) {
        if (Keys.is(key, KeyCode.DELETE)) {
            return model.selectedRow().map(row -> new BreakpointsModel.Command(BreakpointsModel.Action.REMOVE, row));
        }
        if (key.isCharIgnoreCase(' ')) {
            return model.selectedRow().map(row -> new BreakpointsModel.Command(BreakpointsModel.Action.TOGGLE, row));
        }
        return model.press(OverlayInput.key(key)).map(row -> new BreakpointsModel.Command(BreakpointsModel.Action.OPEN, row));
    }

    public void render(Frame frame, Rect area) {
        OverlayRegion bounds = OverlayInput.region(area);
        if (!model.isOpen() || bounds.width() < MIN_WIDTH || bounds.height() < MIN_HEIGHT) {
            return;
        }
        BreakpointsModel.View preview = model.view();
        int width = Math.min(MAX_WIDTH, bounds.width() - 2);
        int shown = Math.max(1, Math.min(preview.rows().size(), MAX_ROWS));
        int height = Math.min(bounds.height() - 2, shown + 2);
        OverlayRegion panelRegion = new OverlayRegion(bounds.x() + (bounds.width() - width) / 2,
                bounds.y() + (bounds.height() - height) / 2, width, height);
        Rect panel = OverlayInput.rect(panelRegion);
        frame.renderWidget(Clear.INSTANCE, panel);
        Block block = Block.builder().title("Breakpoints (" + preview.rows().size() + ")").borders(Borders.ALL)
                .borderType(BorderType.ROUNDED).build();
        frame.renderWidget(block, panel);
        Rect innerArea = block.inner(panel);
        model.layout(panelRegion, OverlayInput.region(innerArea));
        frame.renderWidget(Paragraph.builder().text(Text.from(lines(model.view(), innerArea.width()))).build(),
                innerArea);
    }

    private static List<Line> lines(BreakpointsModel.View view, int width) {
        if (view.rows().isEmpty()) {
            return List.of(Line.from(Span.styled(fit(NONE, width), DIM)));
        }
        List<Line> lines = new ArrayList<>();
        int last = Math.min(view.rows().size(), view.firstVisible() + view.visibleRows());
        for (int index = view.firstVisible(); index < last; index++) {
            lines.add(rowLine(view.rows().get(index), index == view.selected(), width));
        }
        return lines;
    }

    private static Line rowLine(BreakpointsModel.Row row, boolean chosen, int width) {
        DebugCapability.SourceBreakpoint point = row.breakpoint();
        String condition = point.condition().isEmpty() ? "" : "  if " + point.condition();
        String text = String.format(Locale.ROOT, "%-9s %s:%d  %s%s", row.stateLabel(), row.relativePath(),
                row.line() + 1, row.text().strip(), condition);
        Style style = chosen ? SELECTED : point.enabled() ? Style.EMPTY : DIM;
        return Line.from(Span.styled(fit(text, width), style));
    }

    private static String fit(String value, int width) {
        if (width <= 0) {
            return "";
        }
        return CharWidth.of(value) <= width ? value : CharWidth.substringByWidth(value, width);
    }
}
