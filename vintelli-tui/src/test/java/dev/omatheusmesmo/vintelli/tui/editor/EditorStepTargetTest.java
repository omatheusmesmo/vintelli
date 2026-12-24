package dev.omatheusmesmo.vintelli.tui.editor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugFrame;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.StepInTarget;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class EditorStepTargetTest {

    private static final Rect AREA = new Rect(0, 0, 60, 8);
    private static final String TEXT = "service.save(mapper.toEntity(dto.trim()));\n";
    private static final int TEXT_LEFT = 5;
    private static final List<StepInTarget> TARGETS = List.of(new StepInTarget(1, "save(..)", 1, 9, 1, 42),
            new StepInTarget(2, "toEntity(..)", 1, 21, 1, 41), new StepInTarget(3, "trim()", 1, 34, 1, 40));

    @TempDir Path project;

    @Test
    void everyCallNameIsHighlightedAndTheSelectedOneDiffersInEveryShippedTheme() throws IOException {
        for (String theme : List.of("dark", "darcula")) {
            ShellThemes themes = new ShellThemes(theme, (Path) null);
            BuiltinEditor editor = open(themes, theme + ".java");

            editor.showStepTargets(frame(theme + ".java"), TARGETS, 1);
            Buffer buffer = render(editor, themes);

            Style plain = style(themes, "smart-step-target");
            Style selected = style(themes, "smart-step-target-selected");
            assertNotEquals(plain.bg(), selected.bg(), theme);
            assertBackground(buffer, 8, 12, plain, theme);
            assertBackground(buffer, 20, 28, selected, theme);
            assertBackground(buffer, 33, 37, plain, theme);
            assertNotEquals(plain.bg(), cellAt(buffer, 12).bg(), "the argument list is not highlighted in " + theme);
            assertNotEquals(plain.bg(), cellAt(buffer, 19).bg(), "the receiver is not highlighted in " + theme);
        }
    }

    @Test
    void theCellsOfACallAnswerItsIndexAndClearingRemovesTheHighlights() throws IOException {
        ShellThemes themes = new ShellThemes("dark", (Path) null);
        BuiltinEditor editor = open(themes, "clicks.java");
        editor.showStepTargets(frame("clicks.java"), TARGETS, 0);
        render(editor, themes);

        assertEquals(0, editor.stepTargetAt(AREA.x() + TEXT_LEFT + 8, AREA.y()));
        assertEquals(1, editor.stepTargetAt(AREA.x() + TEXT_LEFT + 27, AREA.y()));
        assertEquals(2, editor.stepTargetAt(AREA.x() + TEXT_LEFT + 33, AREA.y()));
        assertEquals(-1, editor.stepTargetAt(AREA.x() + TEXT_LEFT + 12, AREA.y()));

        editor.clearStepTargets();
        Buffer buffer = render(editor, themes);

        assertNotEquals(style(themes, "smart-step-target").bg(), cellAt(buffer, 20).bg());
        assertEquals(-1, editor.stepTargetAt(AREA.x() + TEXT_LEFT + 8, AREA.y()));
    }

    private static void assertBackground(Buffer buffer, int from, int to, Style expected, String theme) {
        for (int column = from; column < to; column++) {
            assertEquals(expected.bg(), cellAt(buffer, column).bg(), "text column " + column + " in " + theme);
        }
    }

    private static Style cellAt(Buffer buffer, int textColumn) {
        return buffer.get(AREA.x() + TEXT_LEFT + textColumn, AREA.y()).style();
    }

    private DebugFrame frame(String name) throws IOException {
        return new DebugFrame("main", project.toRealPath().resolve(name).toString(), 1, 1);
    }

    private BuiltinEditor open(ShellThemes themes, String name) throws IOException {
        Path file = project.toRealPath().resolve(name);
        Files.writeString(file, TEXT);
        return new BuiltinEditor(project.toRealPath(), null, themes::editorPalette);
    }

    private static Buffer render(BuiltinEditor editor, ShellThemes themes) {
        Buffer buffer = Buffer.empty(AREA);
        editor.element().render(Frame.forTesting(buffer), AREA, context(themes));
        return buffer;
    }

    private static Style style(ShellThemes themes, String role) {
        return EditorElement.roleStyle(context(themes), role);
    }

    private static DefaultRenderContext context(ShellThemes themes) {
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(themes.engine());
        context.focusManager().setFocus(BuiltinEditor.TEXT_AREA_ID);
        return context;
    }
}
