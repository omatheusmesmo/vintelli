package dev.omatheusmesmo.vintelli.tui;

import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.bindings.KeyTrigger;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.omatheusmesmo.vintelli.tui.menu.MenuEntry;
import dev.omatheusmesmo.vintelli.api.statusbar.StatusBarWidget;
import dev.omatheusmesmo.vintelli.api.statusbar.StatusBarWidgetContributor;

import java.util.List;
import java.util.Optional;

/**
 * SPI for one tool window in the TUI shell, such as Run, Terminal or Problems.
 * Implementations are CDI beans of the modules that render the shell, so the
 * shell collects every exposed {@code ToolWindow} and builds its tab bar from
 * the result: adding a tool window never requires a shell change.
 *
 * <p>The SPI lives here and not in {@code vintelli-api} because the render
 * and key handling signatures use TamboUI types; the shell state read model
 * that leaves the TUI layer is the TamboUI-free
 * {@link dev.omatheusmesmo.vintelli.api.ShellStateSnapshot}.
 *
 * <p>Tab order is deterministic: the registry sorts by ascending
 * {@link #ordinal()} and ties break by the natural order of {@link #id()}.
 *
 * <p>The shortcut is the single character that selects the tab directly.
 * Registry validation rejects duplicates and the shell reserved keys
 * {@code j}, {@code k} and {@code q}. While the active window reports
 * {@link #capturesInput()} as true, the shell passes every key to it except
 * the keys that must stay reachable everywhere: escape ({@link KeyCode#ESCAPE})
 * hands focus back to the shell navigation, and the reserved keymap chords
 * (the {@code SearchEverywhere}, {@code KeymapHelp} and
 * {@code Activate<Name>ToolWindow} actions, chord triggers only, never bare
 * printable characters) route to the shell actions instead of the window, so
 * switching stays possible without bare digit keys no matter which input has
 * focus. {@code quit} is deliberately not reserved: a capturing terminal
 * window keeps Ctrl+C for its own signal. The shell keeps the focus until the
 * tab is reselected, so the capturing window receives no other keys in
 * between.
 *
 * <p>Status bar and menu contributions use default methods, so existing
 * implementations keep compiling as the shell grows.
 */
public interface ToolWindow extends StatusBarWidgetContributor {

    /**
     * Dock anchor for the tool window: left, right, or bottom stripe.
     * The tab bar is always rendered on the bottom stripe; this anchor
     * controls where the tool window's content panel appears when active.
     */
    enum Anchor {
        LEFT,
        RIGHT,
        BOTTOM
    }

    default List<MenuEntry> menuEntries() {
        return List.of();
    }

    /**
     * Optional status bar items contributed by this tool window. The shell
     * reads them on every render, so implementations can reflect live state.
     */
    @Override
    default List<StatusBarWidget> statusBarWidgets() {
        return List.of();
    }

    /**
     * Stable identifier of the tool window, unique across the registry.
     */
    String id();

    /**
     * Human readable title shown in the tab bar and as the content block title.
     */
    String title();

    /**
     * Text of the pane header row above the window. Windows that show the state
     * of an active item, such as an agent session, extend it; the default is
     * {@link #title()}.
     */
    default String headerTitle() {
        return title();
    }

    /**
     * Character that selects this tool window directly, for example {@code '4'}.
     * The keymap binds it as {@code Alt+<char>} and as the bare character.
     * {@link #NO_SHORTCUT} gives the window no direct chord: it is opened by the
     * action that fills it, the tab row, its strip icon and the command palette.
     */
    char shortcut();

    /** The {@link #shortcut()} of a window that has no direct chord. */
    char NO_SHORTCUT = '\0';

    /**
     * Whether a layout that has no stored visibility shows this window. The
     * windows anchored right start hidden, and so does a window that only holds
     * the result of an action.
     */
    default boolean visibleByDefault() {
        return anchor() != Anchor.RIGHT;
    }

    /**
     * Second chord that activates this window besides {@code Alt+<shortcut>},
     * for example {@code Alt+F12} for Terminal, the IntelliJ chord a terminal
     * can deliver. Empty by default.
     */
    default Optional<KeyTrigger> extraChord() {
        return Optional.empty();
    }

    /**
     * Declarative tab position; lower values come first. Ties break by {@link #id()}.
     */
    int ordinal();

    /**
     * Single-column glyph of the stripe icon and of the tab row marker in the
     * Nerd Font icon mode. An empty value or a glyph wider than one column
     * keeps the shortcut digit in the tab row and uses the first letter of
     * {@link #title()} on the stripe. The ASCII icon mode uses the same
     * letter on the stripe and keeps the shortcut digit in the tab row.
     */
    default String icon() {
        return "";
    }

    /**
     * Dock anchor where this tool window's content panel is rendered.
     * Defaults to {@link Anchor#BOTTOM} for backward compatibility.
     */
    default Anchor anchor() {
        return Anchor.BOTTOM;
    }

    /**
     * Renders the tool window into the content area the shell assigns to the
     * selected tab.
     */
    void render(Frame frame, Rect area);

    /**
     * Handles a key event while this tool window is active. Returns {@code true}
     * to consume the event and keep the shell from applying its own shortcuts,
     * or {@code false} to let the shell fall back to its defaults.
     */
    boolean handleKey(KeyEvent event);

    /**
    /**
     * Names a command action produced by a key before it reaches this window.
     * The shell dispatches and authorizes named actions centrally.
     */
    default String actionForKey(KeyEvent event) {
        return null;
    }

    /** Whether this window needs first refusal before shell navigation bindings. */
    default boolean shouldHandleKeyBeforeShell(KeyEvent event) {
        return actionForKey(event) != null;
    }

    /** Executes one named window action after the shell has authorized it. */
    default boolean performAction(String actionId) {
        return false;
    }

    /** Executes a keyboard-triggered named action after shell authorization. */
    default boolean performAction(String actionId, KeyEvent event) {
        return performAction(actionId);
    }

    /**
     * Whether the command palette lists this named action in the current state;
     * a window hides an action it cannot run now, for example one that needs a
     * selected row.
     */
    default boolean actionAvailable(String actionId) {
        return true;
    }

    /** Names a command action produced by a mouse click, if any. */
    default String actionForMouse(MouseEvent event) {
        return null;
    }

    /**
     * Handles mouse input for a window that owns a coordinate-based list.
     *
     * @return true when the event was consumed
     */
    default boolean handleMouse(MouseEvent event) {
        return false;
    }

    /** Handles mouse input with the active content bounds for windows whose hit targets follow layout. */
    default boolean handleMouse(MouseEvent event, Rect area) {
        return handleMouse(event);
    }

    /**
     * Claims the whole keyboard while this tool window is active: the shell
     * routes every key to {@link #handleKey(KeyEvent)} except escape, which
     * returns focus to the shell navigation, and except the reserved keymap
     * chords listed in the interface contract. Choose this only for windows
     * that need full text entry, such as terminal or chat input.
     */
    default boolean capturesInput() {
        return false;
    }

    /**
     * Whether the quit chord belongs to this window while it captures input. A
     * terminal or a chat takes it as an interrupt or an edit key, which is the
     * default for a capturing window. A list that captures only to receive its
     * arrow and Enter keys returns false, so Ctrl+C still quits the shell from
     * it.
     */
    default boolean claimsQuitChord() {
        return capturesInput();
    }
}
