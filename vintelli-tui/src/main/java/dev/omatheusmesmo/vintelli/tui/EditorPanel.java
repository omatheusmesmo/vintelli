package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.keymap.Keymap;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;

import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * The editor pane body: the open document with its navigation bar or the
 * selected diff tab, or the start screen while no tab is open. It draws the
 * {@link EditorController} state, routes the navigation keys and the editor bar
 * and text pointer events to the controller and the editor. The tab bar and the
 * pane header stay with {@link EditorHeader}.
 */
final class EditorPanel {

    private final EditorController controller;
    private final BuiltinEditor editor;
    private final EditorStartScreen startScreen;

    EditorPanel(EditorController controller, BuiltinEditor editor, ShellThemes themes, Supplier<Keymap> keymap,
            Path projectRoot) {
        this.controller = controller;
        this.editor = editor;
        this.startScreen = new EditorStartScreen(projectRoot, keymap, themes);
        if (editor != null) {
            editor.bindKeymap(keymap);
        }
    }

    /**
     * The body of the editor pane. It runs while the pane renders, which is what
     * refreshes the breadcrumb segments of the open document.
     */
    Element content() {
        if (editor != null && editor.hasOpenTab()) {
            controller.refreshNavigation();
            return editor.element();
        }
        return startScreen.element();
    }

    /**
     * Routes a click on the editor bar, a tab or a breadcrumb segment.
     *
     * @return true when the click was taken by the editor bar
     */
    boolean clicked(MouseEvent mouse) {
        return controller.clickEditorBar(mouse.x(), mouse.y(), mouse.button() == MouseButton.MIDDLE);
    }

    boolean hover(MouseEvent mouse) {
        return controller.hoverEditorBar(mouse.x(), mouse.y());
    }

    /**
     * Routes a press, drag, release, motion or wheel event over the text of the open document. A left press with Ctrl
     * held over the text goes to the definition of the symbol under the pointer, as a Ctrl+click does in IntelliJ. A
     * motion with Ctrl held underlines that symbol instead, and any other event clears the underline.
     *
     * @return true when the editor took the pointer event
     */
    boolean pointer(MouseEvent mouse) {
        if (editor == null) {
            return false;
        }
        if (mouse.kind() == MouseEventKind.MOVE) {
            boolean hoverChanged = editor.hoverLink(mouse);
            editor.handlePointer(mouse);
            return hoverChanged;
        }
        editor.clearLinkHover();
        if (isDefinitionClick(mouse) && editor.placeCaretAt(mouse)) {
            controller.navigateToSymbol(false);
            return true;
        }
        return editor.handlePointer(mouse);
    }

    private static boolean isDefinitionClick(MouseEvent mouse) {
        KeyModifiers modifiers = mouse.modifiers();
        return mouse.isPress() && mouse.isLeftButton() && modifiers.ctrl() && !modifiers.alt() && !modifiers.shift();
    }

    /**
     * Routes the keys of the focused navigation bar: arrows move the segment
     * cursor, Enter opens it and Escape returns to the text. When the navigation
     * bar is not focused, Escape cancels a navigation request that still waits
     * for the language server.
     *
     * @return true when the key was taken by the navigation bar
     */
    boolean handleNavigationKey(KeyEvent key) {
        if (!controller.navigationBarFocused()) {
            return Keys.is(key, KeyCode.ESCAPE) && controller.cancelPendingNavigation();
        }
        if (Keys.is(key, KeyCode.ESCAPE)) {
            controller.returnToEditor();
            return true;
        }
        if (Keys.is(key, KeyCode.LEFT) || Keys.is(key, KeyCode.UP)) {
            controller.previousNavigationSegment();
            return true;
        }
        if (Keys.is(key, KeyCode.RIGHT) || Keys.is(key, KeyCode.DOWN)) {
            controller.nextNavigationSegment();
            return true;
        }
        return Keys.is(key, KeyCode.ENTER) && controller.openSelectedSegment();
    }
}
