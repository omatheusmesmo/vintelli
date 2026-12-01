package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorTabCloseTest {

    private static final Rect TABS = new Rect(0, 0, 80, 2);

    @TempDir
    Path project;

    @Test
    void closeIconFollowsUnicodeSettingAndHoverWithoutShiftingTabs() throws IOException {
        Files.writeString(project.resolve("Alpha.java"), "class Alpha {}\n");
        Files.writeString(project.resolve("Beta.java"), "class Beta {}\n");
        withIconFace("nerd", () -> {
            BuiltinEditor editor = editor();
            editor.open(new OpenRequest(project.resolve("Alpha.java"), 0));
            editor.open(new OpenRequest(project.resolve("Beta.java"), 0));

            String initial = rowText(renderTabs(editor, true), 0);
            assertTrue(initial.contains("Beta.java ×"), initial);
            assertFalse(initial.contains("Alpha.java ×"), initial);
            int betaColumn = initial.indexOf("Beta.java");

            int alphaColumn = initial.indexOf("Alpha.java");
            assertTrue(editor.hoverTabBar(alphaColumn, 0));
            String hovered = rowText(renderTabs(editor, true), 0);
            assertTrue(hovered.contains("Alpha.java ×"), hovered);
            assertEquals(betaColumn, hovered.indexOf("Beta.java"), "hovering must not shift tabs");

            assertTrue(editor.hoverTabBar(79, 0));
            String unhovered = rowText(renderTabs(editor, true), 0);
            assertFalse(unhovered.contains("Alpha.java ×"), unhovered);

            String ascii = rowText(renderTabs(editor, false), 0);
            assertTrue(ascii.contains("Beta.java x"), ascii);
            assertFalse(ascii.contains("Beta.java ×"), ascii);
        });
    }

    @Test
    void closeIconHitAreaDoesNotSelectTabAndTitleStillSelectsIt() throws IOException {
        Files.writeString(project.resolve("Alpha.java"), "class Alpha {}\n");
        Files.writeString(project.resolve("Beta.java"), "class Beta {}\n");
        withIconFace("nerd", () -> {
            BuiltinEditor editor = editor();
            editor.open(new OpenRequest(project.resolve("Alpha.java"), 0));
            editor.open(new OpenRequest(project.resolve("Beta.java"), 0));

            String initial = rowText(renderTabs(editor, true), 0);
            int alphaTitleX = initial.indexOf("Alpha.java");
            assertTrue(editor.hoverTabBar(alphaTitleX, 0));
            String hovered = rowText(renderTabs(editor, true), 0);
            int alphaCloseX = hovered.indexOf("Alpha.java ×") + "Alpha.java ".length();

            assertEquals(0, editor.tabAt(alphaTitleX, 0));
            assertEquals(-1, editor.closeTabAt(alphaTitleX, 0));
            assertEquals(0, editor.closeTabAt(alphaCloseX, 0));
            assertEquals(-1, editor.tabAt(alphaCloseX, 0));
        });
    }

    @Test
    void unsavedPromptRendersOverNarrowEditorWithoutCuttingFilename() throws IOException {
        Path file = project.resolve("src/A.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "class A {}\n");
        BuiltinEditor editor = editor();
        editor.open(new OpenRequest(file, 0));
        editor.insert("x");
        assertEquals(BuiltinEditor.CloseResult.CONFIRM_REQUIRED, editor.closeActive());
        assertTrue(editor.status().startsWith("Discard unsaved changes to "));

        Rect narrow = new Rect(0, 0, 34, 8);
        Buffer buffer = Buffer.empty(narrow);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null).engine());
        editor.element().render(Frame.forTesting(buffer), narrow, context);

        StringBuilder screen = new StringBuilder();
        for (int y = 0; y < narrow.height(); y++) {
            screen.append(rowText(buffer, y)).append('\n');
        }
        String text = screen.toString();
        assertTrue(text.contains("Unsaved Changes"), text);
        assertTrue(text.contains("A.java"), text);
        assertTrue(text.contains("[y/N]"), text);
    }

    private BuiltinEditor editor() {
        ShellThemes themes = new ShellThemes("dark", (Path) null);
        return new BuiltinEditor(project, null, themes::editorPalette);
    }

    private static Buffer renderTabs(BuiltinEditor editor, boolean unicode) {
        Buffer buffer = Buffer.empty(TABS);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null).engine());
        editor.renderTabBar(Frame.forTesting(buffer), TABS, context, false, " ", unicode);
        return buffer;
    }

    private static String rowText(Buffer buffer, int y) {
        StringBuilder text = new StringBuilder();
        for (int x = 0; x < buffer.width(); x++) {
            text.append(buffer.get(x, y).symbol());
        }
        return text.toString();
    }

    private static void withIconFace(String face, Runnable body) {
        String previous = System.getProperty(IconMode.CONFIG_PROPERTY);
        System.setProperty(IconMode.CONFIG_PROPERTY, face);
        try {
            body.run();
        } finally {
            if (previous == null) {
                System.clearProperty(IconMode.CONFIG_PROPERTY);
            } else {
                System.setProperty(IconMode.CONFIG_PROPERTY, previous);
            }
        }
    }
}

