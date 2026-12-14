package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorChangeBarTest {

    private static final Rect AREA = new Rect(0, 0, 60, 12);
    private static final int BAR_X = 3;
    private static final String FILE = "Changes.txt";
    private static final String HEAD = "alpha\nbeta\nremoved\ngamma\ndelta\nepsilon\n";
    private static final String BUFFER = "alpha\nadded\nbeta\ngamma\ndelta-edited\nepsilon\n";
    private static final String RESTORED = "alpha\nadded\nbeta\nremoved\ngamma\ndelta-edited\nepsilon\n";

    @TempDir
    Path temp;

    private Path root;
    private final ShellThemes themes = new ShellThemes("dark", (Path) null);
    private String previousIconMode;

    @BeforeEach
    void setUp() throws IOException {
        root = temp.toRealPath();
        previousIconMode = System.getProperty(IconMode.CONFIG_PROPERTY);
    }

    @AfterEach
    void restoreIconMode() {
        if (previousIconMode == null) {
            System.clearProperty(IconMode.CONFIG_PROPERTY);
        } else {
            System.setProperty(IconMode.CONFIG_PROPERTY, previousIconMode);
        }
    }

    @Test
    void theBarShowsOneGlyphPerKindOfChangeAndNothingOnUnchangedRows() throws IOException {
        BuiltinEditor editor = openWithHead(BUFFER, HEAD);
        Buffer buffer = render(editor);
        boolean ascii = editor.icons().mode() == IconMode.ASCII;

        assertEquals(VcsChanges.glyph(LineHunks.Kind.ADDED, ascii), buffer.get(BAR_X, 1).symbol());
        assertEquals(VcsChanges.glyph(LineHunks.Kind.DELETED, ascii), buffer.get(BAR_X, 3).symbol());
        assertEquals(VcsChanges.glyph(LineHunks.Kind.MODIFIED, ascii), buffer.get(BAR_X, 4).symbol());
        assertEquals(" ", buffer.get(BAR_X, 0).symbol());
        assertEquals(" ", buffer.get(BAR_X, 2).symbol());
        assertEquals(" ", buffer.get(BAR_X, 5).symbol());
    }

    @Test
    void aBreakpointOnAModifiedLineShowsItsMarkerNextToTheChangeBar() throws IOException {
        System.setProperty(IconMode.CONFIG_PROPERTY, "ascii");
        BuiltinEditor editor = openWithHead(BUFFER, HEAD);
        editor.toggleBreakpoint(4);
        Buffer buffer = render(editor);

        assertEquals(VcsChanges.glyph(LineHunks.Kind.MODIFIED, true), buffer.get(BAR_X, 4).symbol());
        assertNotEquals(" ", buffer.get(0, 4).symbol(), "the breakpoint keeps its own column on the changed row");
    }

    @Test
    void filesWithoutAHeadShowNoBarAtAll() throws IOException {
        Files.writeString(root.resolve(FILE), BUFFER);
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        editor.open(new OpenRequest(root.resolve(FILE), 0));
        editor.vcsStatus(Map.of(), Map.of());
        Buffer buffer = render(editor);

        for (int row = 0; row < 7; row++) {
            assertEquals(" ", buffer.get(BAR_X, row).symbol());
        }
    }

    @Test
    void clickingTheBarOpensThePopupAndRollbackIsOneUndoableEdit() throws IOException {
        BuiltinEditor editor = openWithHead(BUFFER, HEAD);
        render(editor);

        assertTrue(editor.handlePointer(MouseEvent.press(MouseButton.LEFT, BAR_X, 3)));
        assertEquals(LineHunks.Kind.DELETED, editor.changePopup().hunk().kind());

        assertTrue(editor.handleKey(KeyEvent.ofChar('r')));
        assertEquals(RESTORED, editor.openText(root.resolve(FILE)).orElseThrow());
        assertNull(editor.changePopup());

        assertTrue(editor.undo());
        assertEquals(BUFFER, editor.openText(root.resolve(FILE)).orElseThrow());
    }

    @Test
    void thePopupClosesWhenAnotherFileBecomesTheActiveOne() throws IOException {
        BuiltinEditor editor = openWithHead(BUFFER, HEAD);
        render(editor);
        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, BAR_X, 3));
        assertNotNull(editor.changePopup());

        Files.writeString(root.resolve("Other.txt"), "other\n");
        editor.open(new OpenRequest(root.resolve("Other.txt"), 0));

        assertNull(editor.changePopup());
        assertFalse(editor.changePopupOpen());
    }

    @Test
    void aPlainKeyClosesThePopupAndTheNextLetterIsTypedIntoTheBuffer() throws IOException {
        BuiltinEditor editor = openWithHead(BUFFER, HEAD);
        render(editor);
        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, BAR_X, 3));

        editor.handleKey(KeyEvent.ofKey(KeyCode.DOWN));
        assertNull(editor.changePopup());
        editor.handleKey(KeyEvent.ofChar('x'));

        assertEquals("alpha\nxadded\nbeta\ngamma\ndelta-edited\nepsilon\n",
                editor.openText(root.resolve(FILE)).orElseThrow());
    }

    private BuiltinEditor openWithHead(String buffer, String head) throws IOException {
        Files.writeString(root.resolve(FILE), buffer);
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        editor.open(new OpenRequest(root.resolve(FILE), 0));
        editor.vcsStatus(Map.of(), Map.of(FILE, Optional.of(head)));
        return editor;
    }

    private static Buffer render(BuiltinEditor editor) {
        Buffer buffer = Buffer.empty(AREA);
        editor.element().render(Frame.forTesting(buffer), AREA, DefaultRenderContext.createEmpty());
        return buffer;
    }
}
