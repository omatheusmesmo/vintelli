package dev.omatheusmesmo.vintelli.tui.editor;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.css.cascade.PseudoClassState;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Span;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.toolkit.element.Size;
import dev.tamboui.toolkit.element.StyledElement;

import java.util.ArrayList;
import java.util.List;

/**
 * Tab row of the built-in editor: the open files on the first row, an accent
 * underline under the selected label on the second. The first column of the
 * label row holds the pane focus mark, so the labels start two columns in.
 *
 * <p>Tabs that do not fit are clipped and the window scrolls, keeping the
 * selected tab visible; a {@code »} glyph on the right marks more tabs and a
 * {@code «} glyph in the separator column marks tabs scrolled away on the left.
 * The styles come from the {@code EditorTabBarElement-*} rules of the active theme.
 */
final class EditorTabBarElement extends StyledElement<EditorTabBarElement> {

    static final int ROWS = 2;

    private static final int LEAD = 2;
    private static final int GAP = 2;
    private static final int OVERFLOW_RESERVE = 2;
    private static final int OVERFLOW_LEFT_RESERVE = 1;

    record Label(Span icon, String text) {
    }

    record Glyphs(String focusMark, String underline, String overflowLeft, String overflowRight, String close) {
    }

    private record Window(int first, int last, boolean overflowRight) {
    }

    private record Slot(int index, int start, int end, int closeStart, int closeEnd) {
    }

    private List<Label> labels = List.of();
    private int selected = -1;
    private int hovered = -1;
    private boolean focused;
    private Glyphs glyphs = new Glyphs(" ", "-", "<", ">", "x");
    private int firstVisible;
    private List<Slot> slots = List.of();
    private Rect renderedArea = Rect.ZERO;

    EditorTabBarElement() {
        id("editor-tabs");
    }

    void update(List<Label> labels, int selected, boolean focused, Glyphs glyphs) {
        this.labels = List.copyOf(labels);
        this.selected = this.labels.isEmpty() ? -1 : Math.clamp(selected, 0, this.labels.size() - 1);
        if (hovered >= this.labels.size()) {
            hovered = -1;
        }
        this.focused = focused;
        this.glyphs = glyphs;
    }

    /**
     * The tab title or icon under a click on the label row, excluding the close
     * icon hit area and everything outside a tab.
     */
    int tabAt(int x, int y) {
        if (renderedArea.isEmpty() || y != renderedArea.y()) {
            return -1;
        }
        for (Slot slot : slots) {
            if (x >= slot.start() && x < slot.end() && !inClose(slot, x)) {
                return slot.index();
            }
        }
        return -1;
    }

    /** The tab whose visible close icon covers {@code (x, y)}, or -1. */
    int closeTabAt(int x, int y) {
        if (renderedArea.isEmpty() || y != renderedArea.y()) {
            return -1;
        }
        for (Slot slot : slots) {
            if (inClose(slot, x)) {
                return slot.index();
            }
        }
        return -1;
    }

    /** Any tab (including its close icon) covering {@code (x, y)}, or -1. */
    int anyTabAt(int x, int y) {
        if (renderedArea.isEmpty() || y != renderedArea.y()) {
            return -1;
        }
        for (Slot slot : slots) {
            if (x >= slot.start() && x < slot.end()) {
                return slot.index();
            }
        }
        return -1;
    }

    /** Updates the hovered tab from a pointer move and reports whether it changed. */
    boolean hover(int x, int y) {
        int next = anyTabAt(x, y);
        if (next == hovered) {
            return false;
        }
        hovered = next;
        return true;
    }

    private static boolean inClose(Slot slot, int x) {
        return slot.closeStart() >= 0 && x >= slot.closeStart() && x < slot.closeEnd();
    }

    @Override
    protected void renderContent(Frame frame, Rect area, RenderContext context) {
        renderedArea = area;
        slots = List.of();
        if (labels.isEmpty() || area.isEmpty()) {
            return;
        }
        Buffer buffer = frame.buffer();
        int rows = Math.min(ROWS, area.height());
        Style base = context.currentStyle();
        buffer.fill(new Rect(area.x(), area.y(), area.width(), rows), new Cell(" ", base));

        int labelRow = area.y();
        Style markerStyle = context.childStyle("marker");
        draw(buffer, area.x(), area.right(), labelRow, focused ? glyphs.focusMark() : " ", markerStyle);

        Style tabStyle = context.childStyle("tab");
        Style selectedStyle = context.childStyle("tab", PseudoClassState.ofSelected());
        Style closeStyle = context.childStyle("close");
        Style underlineStyle = context.childStyle("underline");

        int closeWidth = 1 + CharWidth.of(glyphs.close());
        int[] widths = new int[labels.size()];
        for (int index = 0; index < widths.length; index++) {
            widths[index] = labelWidth(labels.get(index), closeWidth);
        }
        Window window = window(widths, selected, firstVisible, area.width() - LEAD);
        firstVisible = window.first();
        int limit = window.overflowRight() ? area.right() - OVERFLOW_RESERVE : area.right();

        List<Slot> visible = new ArrayList<>();
        int x = area.x() + LEAD + leftReserve(window.first());
        for (int index = window.first(); index <= window.last() && x < limit; index++) {
            if (index > window.first()) {
                x += GAP;
            }
            Label label = labels.get(index);
            boolean isSelected = index == selected;
            boolean showClose = isSelected || index == hovered;
            Style textStyle = isSelected ? selectedStyle : tabStyle;
            int start = x;
            Style iconStyle = base.patch(label.icon().style());
            x = draw(buffer, x, limit, labelRow, label.icon().content(), iconStyle);
            int textLimit = Math.max(x, limit - closeWidth);
            x = draw(buffer, x, textLimit, labelRow, " " + label.text(), textStyle);
            int closeStart = -1;
            int closeEnd = -1;
            if (x + closeWidth <= limit) {
                x = draw(buffer, x, limit, labelRow, " ", textStyle);
                if (showClose) {
                    closeStart = x;
                    x = draw(buffer, x, limit, labelRow, glyphs.close(), textStyle.patch(closeStyle));
                    closeEnd = x;
                } else {
                    x = draw(buffer, x, limit, labelRow, " ".repeat(CharWidth.of(glyphs.close())), textStyle);
                }
            }
            if (isSelected && rows > 1) {
                draw(buffer, start, limit, labelRow + 1, glyphs.underline().repeat(x - start), underlineStyle);
            }
            visible.add(new Slot(index, start, x, closeStart, closeEnd));
        }
        buffer.setStyle(new Rect(area.x(), labelRow, area.width(), 1),
                Style.EMPTY.underlined().underlineColor(context.childStyle("header-rule").fg().orElse(null)));
        if (window.first() > 0) {
            draw(buffer, area.x() + LEAD - 1, area.x() + LEAD, labelRow, glyphs.overflowLeft(),
                    context.childStyle("overflow"));
        }
        if (window.overflowRight()) {
            draw(buffer, area.right() - 1, area.right(), labelRow, glyphs.overflowRight(), context.childStyle("overflow"));
        }
        slots = List.copyOf(visible);
    }

    @Override
    public Size preferredSize(int availableWidth, int availableHeight, RenderContext context) {
        return Size.of(availableWidth, labels.isEmpty() ? 0 : ROWS);
    }

    private static int labelWidth(Label label, int closeWidth) {
        return CharWidth.of(label.icon().content()) + 1 + CharWidth.of(label.text()) + closeWidth;
    }

    private static int draw(Buffer buffer, int x, int limit, int y, String text, Style style) {
        if (x >= limit) {
            return x;
        }
        String clipped = CharWidth.substringByWidth(text, limit - x);
        if (clipped.isEmpty()) {
            return x;
        }
        buffer.setString(x, y, clipped, style);
        return x + CharWidth.of(clipped);
    }

    /**
     * The tabs shown from {@code first} on: the scroll position moves back to
     * the selected tab when it is left of the window and forward until the
     * selected tab fits, so the selection is always inside the window.
     */
    private static Window window(int[] widths, int selected, int firstVisible, int region) {
        int count = widths.length;
        int first = Math.clamp(firstVisible, 0, count - 1);
        if (selected < first) {
            first = selected;
        }
        while (true) {
            int budget = region - leftReserve(first);
            int last = lastFitting(widths, first, budget);
            if (last >= count - 1) {
                return new Window(first, count - 1, false);
            }
            int lastBeforeOverflow = lastFitting(widths, first, budget - OVERFLOW_RESERVE);
            if (lastBeforeOverflow >= selected) {
                return new Window(first, lastBeforeOverflow, true);
            }
            first++;
        }
    }

    private static int leftReserve(int first) {
        return first > 0 ? OVERFLOW_LEFT_RESERVE : 0;
    }

    /** The last tab that fits the budget starting at {@code first}; the first tab always counts, clipped if needed. */
    private static int lastFitting(int[] widths, int first, int budget) {
        int used = 0;
        int last = first;
        for (int index = first; index < widths.length; index++) {
            int add = (index == first ? 0 : GAP) + widths[index];
            if (index > first && used + add > budget) {
                break;
            }
            used += add;
            last = index;
        }
        return last;
    }
}
