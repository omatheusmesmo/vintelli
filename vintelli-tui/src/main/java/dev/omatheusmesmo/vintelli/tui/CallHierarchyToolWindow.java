package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.CallSite;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.tui.hierarchy.CallFetch;
import dev.omatheusmesmo.vintelli.tui.hierarchy.CallTree;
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
 * The Call Hierarchy tool window of the bottom area: the incoming calls of the symbol at the caret, or its outgoing
 * calls, as a tree that expands on demand. Enter expands a node or collapses it again, a click expands it, and Space or
 * a double click opens the call site. The {@code o} key switches between incoming and outgoing calls. Each expansion
 * asks the language server once, and the header tells apart the loading, empty, unavailable and failed states.
 *
 * <p>It has no {@code Alt+digit} chord, like the Find window: Find Usages style actions open it, and so do its tab,
 * the Navigate menu and the command palette. It starts hidden, because it only holds the answer of a request.
 */
@Singleton
public final class CallHierarchyToolWindow implements ToolWindow {

    /** Opens the call site the window selected. */
    @FunctionalInterface
    public interface Opener {
        void open(SourcePosition position);
    }

    private static final String ID = "call-hierarchy";
    private static final String IDLE_HEADER = "Call Hierarchy: press Ctrl+Alt+H on a symbol";
    private static final int PAGE_ROWS = 8;
    private static final int WHEEL_ROWS = 3;
    private static final char TOGGLE_DIRECTION = 'o';
    private static final char OPEN_SITE = ' ';

    private final Provider<ShellThemes> themes;
    private final DoubleClickTracker clicks = new DoubleClickTracker();
    private final LongSupplier nanos;
    private final CallTree tree = new CallTree();
    private CallFetch fetch;
    private Opener opener;
    private int selected;
    private int scroll;
    private boolean revealSelection;
    private Rect lastArea = Rect.ZERO;

    @Inject
    public CallHierarchyToolWindow(Provider<ShellThemes> themes) {
        this(themes, System::nanoTime);
    }

    CallHierarchyToolWindow(Provider<ShellThemes> themes, LongSupplier nanos) {
        this.themes = themes;
        this.nanos = nanos;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "Call Hierarchy";
    }

    @Override
    public char shortcut() {
        return NO_SHORTCUT;
    }

    @Override
    public int ordinal() {
        return 7;
    }

    @Override
    public boolean visibleByDefault() {
        return false;
    }

    public void setFetch(CallFetch fetch) {
        this.fetch = fetch;
    }

    public void setOpener(Opener opener) {
        this.opener = opener;
    }

    /** Replaces the tree with the calls of the symbol at the position and asks for its first level. */
    public void open(String symbol, SourcePosition position, CallTree.Direction direction) {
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
                || Keys.is(event, KeyCode.PAGE_DOWN) || Keys.is(event, KeyCode.ENTER)
                || event.isChar(OPEN_SITE) || event.isChar(TOGGLE_DIRECTION);
    }

    @Override
    public boolean handleKey(KeyEvent event) {
        if (event.isChar(TOGGLE_DIRECTION)) {
            return toggleDirection();
        }
        List<CallTree.Row> rows = tree.rows();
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
        } else if (Keys.is(event, KeyCode.ENTER)) {
            activate(rows.get(selected).node());
        } else if (event.isChar(OPEN_SITE)) {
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
        List<CallTree.Row> rows = tree.rows();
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
        if (clicks.register(index, nanos.getAsLong())) {
            openSelected(rows);
        } else {
            expand(rows.get(index).node());
        }
        return true;
    }

    @Override
    public void render(Frame frame, Rect area) {
        lastArea = area;
        Function<String, Style> roles = roles();
        List<CallTree.Row> rows = tree.rows();
        List<Line> lines = new ArrayList<>();
        lines.add(Line.from(Span.styled(fit(header(), area.width()), roles.apply("tool-window-title"))));
        int viewport = Math.max(0, area.height() - 1);
        keepSelectionVisible(rows.size(), viewport);
        for (int index = scroll; index < Math.min(rows.size(), scroll + viewport); index++) {
            lines.add(line(rows.get(index), index == selected, area.width(), roles));
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).style(roles.apply("tool-window")).build(), area);
    }

    /** The header line: the direction and the symbol, or the state the tree is in. */
    String header() {
        CallTree.Direction direction = tree.direction();
        String target = tree.symbol() + "  (" + TOGGLE_DIRECTION + ": " + direction.otherTitle() + ")";
        return switch (tree.status()) {
            case IDLE -> IDLE_HEADER;
            case LOADING -> direction.title() + " of " + target + ": loading...";
            case READY -> direction.title() + " of " + target;
            case EMPTY -> "No " + direction.noun() + " of " + target;
            case UNAVAILABLE -> "Call hierarchy unavailable: " + tree.reason();
            case FAILED -> "Call hierarchy failed: " + tree.reason();
        };
    }

    private Line line(CallTree.Row row, boolean chosen, int width, Function<String, Style> roles) {
        CallTree.Node node = row.node();
        CallSite site = node.site();
        String marker = chosen ? "> " : "  ";
        String indent = "  ".repeat(row.depth());
        String container = site.container().isEmpty() ? "" : "  " + site.container();
        String location = "  " + String.valueOf(site.position().filePath().getFileName()) + ":"
                + (site.position().line() + 1);
        String note = node.note().isEmpty() ? "" : "  (" + node.note() + ")";
        String text = marker + indent + glyph(node.state()) + " " + site.symbol() + container + location + note;
        return Line.from(Span.styled(fit(text, width), roles.apply(chosen ? "tool-window-title" : "tool-window")));
    }

    private static String glyph(CallTree.NodeState state) {
        return switch (state) {
            case COLLAPSED -> "+";
            case LOADING -> "~";
            case EXPANDED -> "-";
            case EMPTY -> ".";
            case FAILED -> "!";
        };
    }

    private boolean toggleDirection() {
        if (tree.position() == null) {
            return false;
        }
        open(tree.symbol(), tree.position(), tree.direction().toggled());
        return true;
    }

    /** Enter: expands a collapsed node, collapses an expanded one, and retries a failed expansion. */
    private void activate(CallTree.Node node) {
        if (node.state() == CallTree.NodeState.EXPANDED) {
            tree.collapse(node);
        } else {
            expand(node);
        }
    }

    private void expand(CallTree.Node node) {
        if (fetch == null) {
            return;
        }
        tree.expand(node).ifPresent(expansion -> fetch.fetch(node.site().position(), tree.direction(),
                result -> tree.receiveChildren(expansion, result)));
    }

    private void openSelected(List<CallTree.Row> rows) {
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
