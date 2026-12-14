package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentChangeEditorTest {

    private static final Rect AREA = new Rect(0, 0, 60, 12);
    private static final Rect TABS = new Rect(0, 0, 80, 2);
    private static final int BAR_X = 3;
    private static final String FILE = "Agent.txt";
    private static final String BEFORE_AGENT = "alpha\nbeta\nremoved\ngamma\ndelta\nepsilon\n";
    private static final String BUFFER = "alpha\nadded\nbeta\ngamma\ndelta-edited\nepsilon\n";
    private static final String VCS_HEAD = "alpha\nbeta\ngamma\nold delta\nepsilon\n";

    @TempDir
    Path temp;

    private Path root;
    private final ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
    private String previousIconMode;

    @BeforeEach
    void setUp() throws IOException {
        root = temp.toRealPath();
        previousIconMode = System.getProperty(IconMode.CONFIG_PROPERTY);
        System.setProperty(IconMode.CONFIG_PROPERTY, "ascii");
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
    void theAgentHunksTakeTheBarInTheAgentChangeRoleAndClearWhenTheChangesAreReviewed() throws IOException {
        BuiltinEditor editor = openAgentEdited();
        Buffer buffer = render(editor);
        DefaultRenderContext context = context();

        assertEquals(VcsChanges.glyph(LineHunks.Kind.ADDED, true), buffer.get(BAR_X, 1).symbol());
        Style agentStyle = EditorElement.roleStyle(context, "agent-change");
        assertTrue(agentStyle.fg().isPresent(), "the agent-change role resolves to a colour");
        assertEquals(agentStyle.fg(), buffer.get(BAR_X, 1).style().fg());
        assertNotEquals(EditorElement.roleStyle(context, "vcs-added").fg(), agentStyle.fg());

        editor.publishAgentChanges(Map.of(), Set.of());
        assertEquals(" ", render(editor).get(BAR_X, 1).symbol());
    }

    @Test
    void aFileWhoseChangesCannotBeComparedKeepsItsTabMarkerButShowsNoBar() throws IOException {
        Files.writeString(root.resolve(FILE), BUFFER);
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        editor.open(new OpenRequest(root.resolve(FILE), 0));
        editor.publishAgentChanges(Map.of(), Set.of(root.resolve(FILE)));

        assertTrue(editor.hasAgentChanges(FILE));
        assertEquals(" ", render(editor).get(BAR_X, 1).symbol());
        assertTrue(rowText(renderTabs(editor)).contains("Agent.txt +"), rowText(renderTabs(editor)));
    }

    @Test
    void theTabMarkerIsShownWhileTheFileHasUnreviewedAgentChangesOnly() throws IOException {
        BuiltinEditor editor = openAgentEdited();
        assertTrue(rowText(renderTabs(editor)).contains("Agent.txt +"), rowText(renderTabs(editor)));

        editor.publishAgentChanges(Map.of(), Set.of());

        assertFalse(editor.hasAgentChanges(FILE));
        assertFalse(rowText(renderTabs(editor)).contains("Agent.txt +"), rowText(renderTabs(editor)));
    }

    @Test
    void rollbackAtTheCaretUndoesAnAgentHunkAsOneUndoableEdit() throws IOException {
        BuiltinEditor editor = openAgentEdited();
        render(editor);
        editor.handleKey(KeyEvent.ofKey(KeyCode.DOWN));

        assertTrue(editor.rollbackChangeAtCaret());
        assertEquals("alpha\nbeta\ngamma\ndelta-edited\nepsilon\n", editor.openText(root.resolve(FILE)).orElseThrow());

        assertTrue(editor.undo());
        assertEquals(BUFFER, editor.openText(root.resolve(FILE)).orElseThrow());
    }

    @Test
    void rollbackAtTheCaretPrefersTheAgentHunkOverTheVcsHunkOnTheSameRow() throws IOException {
        BuiltinEditor editor = openAgentEdited();
        editor.vcsStatus(Map.of(), Map.of(FILE, Optional.of(VCS_HEAD)));
        render(editor);
        for (int step = 0; step < 4; step++) {
            editor.handleKey(KeyEvent.ofKey(KeyCode.DOWN));
        }

        assertTrue(editor.rollbackChangeAtCaret());
        assertEquals("alpha\nadded\nbeta\ngamma\ndelta\nepsilon\n", editor.openText(root.resolve(FILE)).orElseThrow());
    }

    @Test
    void discardingAnOpenFileClosesItsTabWithoutAskingAndIgnoresFilesThatAreNotOpen() throws IOException {
        BuiltinEditor editor = openAgentEdited();

        assertFalse(editor.discardOpenFile(root.resolve("Other.txt")));
        assertTrue(editor.discardOpenFile(root.resolve(FILE)));

        assertTrue(editor.tabs().isEmpty());
        assertFalse(editor.closeConfirmationPending());
        assertTrue(editor.openText(root.resolve(FILE)).isEmpty());
    }

    private BuiltinEditor openAgentEdited() throws IOException {
        Files.writeString(root.resolve(FILE), BUFFER);
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        editor.open(new OpenRequest(root.resolve(FILE), 0));
        editor.publishAgentChanges(Map.of(root.resolve(FILE), Optional.of(BEFORE_AGENT)), Set.of(root.resolve(FILE)));
        return editor;
    }

    private DefaultRenderContext context() {
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(themes.engine());
        return context;
    }

    private Buffer render(BuiltinEditor editor) {
        Buffer buffer = Buffer.empty(AREA);
        editor.element().render(Frame.forTesting(buffer), AREA, context());
        return buffer;
    }

    private Buffer renderTabs(BuiltinEditor editor) {
        Buffer buffer = Buffer.empty(TABS);
        editor.renderTabBar(Frame.forTesting(buffer), TABS, context(), false, " ");
        return buffer;
    }

    private static String rowText(Buffer buffer) {
        StringBuilder text = new StringBuilder();
        for (int x = 0; x < buffer.width(); x++) {
            text.append(buffer.get(x, 0).symbol());
        }
        return text.toString();
    }
}
