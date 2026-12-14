package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.TypeSite;
import dev.omatheusmesmo.vintelli.tui.hierarchy.TypeFetch;
import dev.omatheusmesmo.vintelli.tui.hierarchy.TypeTree;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import dev.tamboui.widgets.paragraph.Paragraph;
import jakarta.inject.Inject;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * The Type Hierarchy tool window of the bottom area: the supertypes or the subtypes of the type at the caret, as a tree
 * that expands on demand. Right expands a node and Left collapses it, a click on its marker expands or collapses it,
 * and Enter or a double click opens the type. The {@code s} key switches between supertypes and subtypes. Each
 * expansion asks the language server once, and the header tells apart the loading, empty, unavailable and failed
 * states.
 *
 * <p>It has no {@code Alt+digit} chord, like the Find window: the Navigate menu and the command
 * palette open it, and so does the {@code Ctrl+H} chord where the keyboard protocol tells it apart from Backspace. It
 * starts hidden, because it only holds the answer of a request.
 */
@Singleton
public final class TypeHierarchyToolWindow implements ToolWindow {

    /** Opens the type the window selected. */
    @FunctionalInterface
    public interface Opener {
        void open(SourcePosition position);
    }

    private static final String ID = "type-hierarchy";
    private static final String IDLE_HEADER = "Type Hierarchy: press Ctrl+H on a type";
    private static final int PAGE_ROWS = 8;
    private static final int WHEEL_ROWS = 3;
    private static final int MARKER_WIDTH = 2;
    private static final int INDENT_WIDTH = 2;
    private static final char TOGGLE_DIRECTION = 's';

    private final Provider<ShellThemes> themes;
    private final DoubleClickTracker clicks = new DoubleClickTracker();
    private final LongSupplier nanos;
    private final TypeTree tree = new TypeTree();
    private TypeFetch fetch;
    private Opener opener;
    private int selected;
    private int scroll;
    private boolean revealSelection;
    private Rect lastArea = Rect.ZERO;

    @Inject
    public TypeHierarchyToolWindow(Provider<ShellThemes> themes) {
        this(themes, System::nanoTime);
    }

    TypeHierarchyToolWindow(Provider<ShellThemes> themes, LongSupplier nanos) {
        this.themes = themes;
        this.nanos = nanos;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "Type Hierarchy";
    }

    @Override
    public char shortcut() {
        return NO_SHORTCUT;
    }

    @Override
    public int ordinal() {
        return 8;
    }

    @Override
    public boolean visibleByDefault() {
        return false;
    }

    public void setFetch(TypeFetch fetch) {
        this.fetch = fetch;
    }

    public void setOpener(Opener opener) {
        this.opener = opener;
    }

    /** Replaces the tree with the types related to the type at the position and asks for its first level. */
    public void open(String symbol, SourcePosition position, TypeTree.Direction direction) {
        long generation = tree.begin(symbol, position, direction);
        selected = 0;
        scroll = 0;
        clicks.reset();
        if (fetch != null) {
            fetch.fetch(position, direction, result -> tree.receiveRoot(generation, result));
        }
    }

    @Override
    public boolean shouldHandleKeyBeforeShell(KeyEvent event) {
        return Keys.is(event, KeyCode.UP) || Keys.is(event, KeyCode.DOWN) || Keys.is(event, KeyCode.PAGE_UP)
                || Keys.is(event, KeyCode.PAGE_DOWN) || Keys.is(event, KeyCode.RIGHT)
                || Keys.is(event, KeyCode.LEFT) || Keys.is(event, KeyCode.ENTER) || event.isChar(TOGGLE_DIRECTION);
    }

    @Override
    public boolean handleKey(KeyEvent event) {
        if (event.isChar(TOGGLE_DIRECTION)) {
            return toggleDirection();
        }
        List<TypeTree.Row> rows = tree.rows();
        if (rows.isEmpty()) {
            return false;
        }
        selected = Math.clamp(selected, 0, rows.size() - 1);
        if (Keys.is(event, KeyCode.UP)) {
            move(-1, rows.size());
        } else if (Keys.is(event, KeyCode.DOWN)) {
            move(1, rows.size());
        } else if (Keys.is(event, KeyCode.PAGE_UP)) {
            move(-PAGE_ROWS, rows.size());
        } else if (Keys.is(event, KeyCode.PAGE_DOWN)) {
            move(PAGE_ROWS, rows.size());
        } else if (Keys.is(event, KeyCode.RIGHT)) {
            expandSelected(rows);
        } else if (Keys.is(event, KeyCode.LEFT)) {
            collapseSelected(rows);
        } else if (Keys.is(event, KeyCode.ENTER)) {
            openSelected(rows);
        } else {
            return false;
        }
        return true;
    }

    @Override
    public boolean handleMouse(MouseEvent event) {
        if (!inside(event.x(), event.y())) {
            return false;
        }
        List<TypeTree.Row> rows = tree.rows();
        if (event.kind() == MouseEventKind.SCROLL_UP || event.kind() == MouseEventKind.SCROLL_DOWN) {
            int direction = event.kind() == MouseEventKind.SCROLL_UP ? -1 : 1;
            scroll = Math.clamp(scroll + direction * WHEEL_ROWS, 0, maxScroll(rows.size()));
            return true;
        }
        if (rows.isEmpty() || !event.isClick() || !event.isLeftButton()) {
            return false;
        }
        int index = scroll + event.y() - lastArea.y() - 1;
        if (event.y() <= lastArea.y() || index >= rows.size()) {
            return false;
        }
        selected = index;
        revealSelection = true;
        TypeTree.Row row = rows.get(index);
        if (clicks.register(index, nanos.getAsLong())) {
            openSelected(rows);
        } else if (event.x() - lastArea.x() == markerColumn(row.depth())) {
            toggle(row.node());
        }
        return true;
    }

    @Override
    public void render(Frame frame, Rect area) {
        lastArea = area;
        Function<String, Style> roles = roles();
        List<TypeTree.Row> rows = tree.rows();
        List<Line> lines = new ArrayList<>();
        lines.add(Line.from(Span.styled(fit(header(), area.width()), roles.apply("tool-window-title"))));
        int viewport = Math.max(0, area.height() - 1);
        keepSelectionVisible(rows.size(), viewport);
        for (int index = scroll; index < Math.min(rows.size(), scroll + viewport); index++) {
            lines.add(line(rows.get(index), index == selected, area.width(), roles));
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).style(roles.apply("tool-window")).build(), area);
    }

    /** The header line: the direction and the type, or the state the tree is in. */
    String header() {
        TypeTree.Direction direction = tree.direction();
        String target = tree.symbol() + "  (" + TOGGLE_DIRECTION + ": " + direction.otherTitle() + ")";
        return switch (tree.status()) {
            case IDLE -> IDLE_HEADER;
            case LOADING -> direction.title() + " of " + target + ": loading...";
            case READY -> direction.title() + " of " + target;
            case EMPTY -> "No " + direction.noun() + " of " + target;
            case UNAVAILABLE -> "Type hierarchy unavailable: " + tree.reason();
            case FAILED -> "Type hierarchy failed: " + tree.reason();
        };
    }

    private Line line(TypeTree.Row row, boolean chosen, int width, Function<String, Style> roles) {
        TypeTree.Node node = row.node();
        TypeSite site = node.site();
        String marker = chosen ? "> " : "  ";
        String indent = " ".repeat(INDENT_WIDTH * row.depth());
        String container = site.container().isEmpty() ? "" : "  " + site.container();
        String location = "  " + String.valueOf(site.position().filePath().getFileName()) + ":"
                + (site.position().line() + 1);
        String note = node.note().isEmpty() ? "" : "  (" + node.note() + ")";
        String text = marker + indent + glyph(node.state()) + " " + site.symbol() + container + location + note;
        return Line.from(Span.styled(fit(text, width), roles.apply(chosen ? "tool-window-title" : "tool-window")));
    }

    private static String glyph(TypeTree.NodeState state) {
        return switch (state) {
            case COLLAPSED -> "+";
            case LOADING -> "~";
            case EXPANDED -> "-";
            case EMPTY -> ".";
            case FAILED -> "!";
        };
    }

    private static int markerColumn(int depth) {
        return MARKER_WIDTH + INDENT_WIDTH * depth;
    }

    private boolean toggleDirection() {
        if (tree.position() == null) {
            return false;
        }
        open(tree.symbol(), tree.position(), tree.direction().toggled());
        return true;
    }

    private void expandSelected(List<TypeTree.Row> rows) {
        TypeTree.Node node = rows.get(selected).node();
        expand(node);
    }

    private void collapseSelected(List<TypeTree.Row> rows) {
        tree.collapse(rows.get(selected).node());
    }

    private void toggle(TypeTree.Node node) {
        if (node.state() == TypeTree.NodeState.EXPANDED) {
            tree.collapse(node);
        } else {
            expand(node);
        }
    }

    private void expand(TypeTree.Node node) {
        if (fetch == null) {
            return;
        }
        tree.expand(node).ifPresent(expansion -> fetch.fetch(node.site().position(), tree.direction(),
                result -> tree.receiveChildren(expansion, result)));
    }

    private void openSelected(List<TypeTree.Row> rows) {
        if (selected < rows.size() && opener != null) {
            opener.open(rows.get(selected).node().site().position());
        }
    }

    private void move(int step, int size) {
        selected = Math.clamp(selected + step, 0, size - 1);
        revealSelection = true;
    }

    /**
     * Scrolls to the selection only after the selection moved, so a wheel scroll of the list survives the next render.
     */
    private void keepSelectionVisible(int size, int viewport) {
        selected = Math.clamp(selected, 0, Math.max(0, size - 1));
        if (viewport > 0 && revealSelection) {
            if (selected < scroll) {
                scroll = selected;
            } else if (selected >= scroll + viewport) {
                scroll = selected - viewport + 1;
            }
        }
        revealSelection = false;
        scroll = Math.clamp(scroll, 0, Math.max(0, size - Math.max(0, viewport)));
    }

    private int maxScroll(int size) {
        return Math.max(0, size - Math.max(0, lastArea.height() - 1));
    }

    private boolean inside(int x, int y) {
        return x >= lastArea.x() && x < lastArea.x() + lastArea.width()
                && y >= lastArea.y() && y < lastArea.y() + lastArea.height();
    }

    private Function<String, Style> roles() {
        ShellThemes active = themes == null ? null : themes.get();
        return role -> active == null ? Style.EMPTY : active.resolver(role).toStyle();
    }

    private static String fit(String value, int width) {
        if (width <= 0) {
            return "";
        }
        return CharWidth.of(value) <= width ? value : CharWidth.substringByWidth(value, width);
    }
}
