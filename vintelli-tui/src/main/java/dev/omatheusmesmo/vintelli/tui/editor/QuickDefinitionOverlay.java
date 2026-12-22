package dev.omatheusmesmo.vintelli.tui.editor;

import java.util.Optional;
import java.util.function.Supplier;

import dev.omatheusmesmo.vintelli.api.ShellEditorPalette;
import dev.omatheusmesmo.vintelli.tui.OverlayInput;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.ColorConverter;
import dev.tamboui.style.Overflow;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.widgets.Clear;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.BorderType;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.input.TextArea;
import dev.tamboui.widgets.input.TextAreaState;

/**
 * The Quick Definition popup: the source of a declaration in a read only text area painted by the same highlighter as
 * the editor, below the caret line, or above it when there is no room.
 */
public final class QuickDefinitionOverlay {

    private static final int SOURCE_ROWS = 15;
    private static final int MIN_WIDTH = 40;
    private static final int MAX_WIDTH = 100;
    private static final int MIN_HEIGHT = 3;

    private final QuickDefinition model;
    private final Supplier<ShellEditorPalette> palette;
    private final EditorSyntaxHighlighter highlighter = new EditorSyntaxHighlighter();
    private QuickDefinition.Target shown;
    private TextAreaState state;

    public QuickDefinitionOverlay(QuickDefinition model, Supplier<ShellEditorPalette> palette) {
        this.model = model;
        this.palette = palette;
    }

    /**
     * @param caret the caret cell in screen coordinates, empty when the caret is scrolled out of view
     */
    public void render(Frame frame, Rect area, Optional<Rect> caret) {
        Optional<QuickDefinition.View> open = model.view();
        if (open.isEmpty() || area.width() < 12 || area.height() < MIN_HEIGHT) {
            return;
        }
        QuickDefinition.Target target = open.get().target();
        String title = titleOf(open.get());
        int longest = target.lines().stream().mapToInt(CharWidth::of).max().orElse(0);
        int width = Math.min(Math.max(Math.max(longest, CharWidth.of(title)) + 2, MIN_WIDTH),
                Math.min(MAX_WIDTH, area.width()));
        Rect panel = place(area, width, Math.min(target.lines().size(), SOURCE_ROWS) + 2, caret);
        frame.renderWidget(Clear.INSTANCE, panel);
        Block block = Block.builder().title(title).borders(Borders.ALL).borderType(BorderType.ROUNDED).build();
        frame.renderWidget(block, panel);
        Rect inner = block.inner(panel);
        if (inner.isEmpty()) {
            return;
        }
        model.layout(OverlayInput.region(panel), inner.height());
        paint(frame, inner, model.view().orElseThrow());
    }

    private void paint(Frame frame, Rect inner, QuickDefinition.View view) {
        QuickDefinition.Target target = view.target();
        if (!target.equals(shown)) {
            shown = target;
            state = new TextAreaState(String.join("\n", target.lines()));
            highlighter.reset();
        }
        state.moveCursorToStart();
        state.ensureCursorVisible(inner.height(), inner.width());
        for (int row = 0; row < view.firstRow() + inner.height() - 1; row++) {
            state.moveCursorDown();
        }
        ShellEditorPalette colors = palette.get();
        highlighter.editorPalette(colors);
        TextArea.builder().style(baseStyle(colors)).highlighter(highlighter, languageOf(target))
                .overflow(Overflow.CLIP).build().render(inner, frame.buffer(), state);
    }

    private static Style baseStyle(ShellEditorPalette colors) {
        Style style = Style.EMPTY;
        if (colors == null) {
            return style;
        }
        style = ColorConverter.INSTANCE.convert(colors.text()).map(style::fg).orElse(style);
        return ColorConverter.INSTANCE.convert(colors.background()).map(style::bg).orElse(style);
    }

    private static String languageOf(QuickDefinition.Target target) {
        boolean java = !target.externalUri().isEmpty() || target.file().toString().endsWith(".java");
        return java ? "java" : "text";
    }

    private static String titleOf(QuickDefinition.View view) {
        return view.count() == 1 ? view.target().header()
                : view.target().header() + "  " + (view.index() + 1) + "/" + view.count() + "  Alt+Left/Right";
    }

    private static Rect place(Rect area, int width, int wanted, Optional<Rect> caret) {
        if (caret.isEmpty()) {
            int height = Math.min(wanted, area.height());
            return new Rect(area.x() + (area.width() - width) / 2, area.y() + (area.height() - height) / 2,
                    width, height);
        }
        Rect cell = caret.get();
        int x = Math.clamp(cell.x(), area.x(), Math.max(area.x(), area.right() - width));
        int below = Math.max(0, area.bottom() - cell.y() - 1);
        int above = Math.max(0, cell.y() - area.y());
        boolean under = wanted <= below || (wanted > above && below >= above);
        int height = Math.max(MIN_HEIGHT, Math.min(wanted, under ? below : above));
        int y = under ? cell.y() + 1 : cell.y() - height;
        return new Rect(x, Math.clamp(y, area.y(), Math.max(area.y(), area.bottom() - height)), width, height);
    }
}
