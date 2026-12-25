package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.ShellHighlightTarget;
import dev.omatheusmesmo.vintelli.api.ShellUnifiedDiff;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.app.ToolkitTestRunner;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.TickEvent;
import dev.tamboui.tui.pilot.Pilot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A highlight and a diff pushed through the write ports go through the normal editor: the file opens at its
 * line, the diff opens in a diff tab, and both leave the other tabs usable.
 */
class PushedTargetShellTest {

    private static final Size SIZE = new Size(120, 30);
    private static final Rect VIEWPORT = new Rect(0, 0, SIZE.width(), SIZE.height());
    private static final Duration SETTLE = Duration.ofMillis(200);

    @TempDir
    Path project;

    private Path main;
    private Path other;
    private BuiltinEditor editor;
    private VintelliShell shell;
    private ToolkitTestRunner runner;
    private Pilot pilot;

    @BeforeEach
    void start() throws Exception {
        main = Files.writeString(project.resolve("Main.java"), numbered("main-line-")).toRealPath();
        Files.createDirectories(project.resolve("src"));
        other = Files.writeString(project.resolve("src/Other.java"), numbered("other-line-")).toRealPath();
        ShellThemes themes = VintelliShellPushTest.themes();
        editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new OpenRequest(main, 0));
        shell = new VintelliShell(ShellConfig.of(List.of(editor), new ShellState(), themes));
        shell.useUiWorkQueue(new UiWorkQueue());
        runner = ToolkitTestRunner.runTest(shell::root, SIZE);
        runner.runner().styleEngine(shell.themes().engine());
        runner.runner().eventRouter().addGlobalHandler(shell);
        shell.bindRedraw(() -> runner.runner().tuiRunner().dispatch(TickEvent.of(0)));
        pilot = runner.pilot();
        pilot.pause(SETTLE);
    }

    @AfterEach
    void stop() {
        runner.close();
    }

    @Test
    void aHighlightOpensTheFileWithTheCaretOnItsOneBasedLine() {
        highlight("src/Other.java", 22);

        assertEquals(other, activeFile());
        assertEquals(21, caretRow());
        assertTrue(screen().contains("other-line-22"), screen());

        closeTab();

        assertEquals(main, activeFile());
        assertTrue(screen().contains("main-line-1"), screen());
    }

    @Test
    void aHighlightOfAnOpenFileMovesTheCaretAndKeepsItsUnsavedText() throws IOException {
        editor.requestFocus();
        pilot.pause(SETTLE);
        press('Z');
        pilot.press(KeyCode.DOWN);
        pilot.pause(SETTLE);

        highlight("Main.java", 40);

        assertEquals(39, caretRow());
        assertTrue(editor.openText(main).orElseThrow().startsWith("Zmain-line-1"), editor.openText(main).orElseThrow());
        assertFalse(Files.readString(main).startsWith("Z"), "the push must not save the buffer");
    }

    @Test
    void aHighlightOfAMissingFileLeavesTheEditorAndSaysWhy() {
        highlight("src/Missing.java", 3);

        assertEquals(main, activeFile());
        assertTrue(screen().contains("main-line-1"), screen());
        assertTrue(screen().contains("Cannot highlight src/Missing.java: no such file"), screen());
    }

    @Test
    void aHighlightNeverOpensAFileThatResolvesOutsideTheProject(@TempDir Path outside) throws IOException {
        Path secret = Files.writeString(outside.resolve("secret.txt"), "outside-content");
        try {
            Files.createSymbolicLink(project.resolve("link.txt"), secret);
        } catch (IOException | UnsupportedOperationException unsupported) {
            assumeTrue(false, "symbolic links are not available");
        }

        highlight("link.txt", 1);

        assertEquals(main, activeFile());
        assertFalse(screen().contains("outside-content"), screen());
        assertTrue(screen().contains("outside the project"), screen());
    }

    @Test
    void aDiffOpensATabThatScrollsWithTheKeyboardAndCloses() {
        show("long.patch", longDiff());

        assertTrue(screen().contains("long.patch"), screen());
        assertTrue(screen().contains("row-01"), screen());
        assertFalse(screen().contains("row-60"), screen());

        pilot.press(KeyCode.END);
        pilot.pause(SETTLE);
        assertTrue(screen().contains("row-60"), screen());
        assertFalse(screen().contains("row-01"), screen());

        pilot.press(KeyCode.HOME);
        pilot.press(KeyCode.PAGE_DOWN);
        pilot.press(KeyCode.PAGE_DOWN);
        pilot.pause(SETTLE);
        assertFalse(screen().contains("row-01"), screen());

        closeTab();

        assertFalse(screen().contains("long.patch"), screen());
        assertEquals(main, activeFile());
        assertTrue(screen().contains("main-line-1"), screen());
    }

    @Test
    void aDiffTabScrollsWithTheWheel() {
        show("long.patch", longDiff());

        for (int turn = 0; turn < 6; turn++) {
            runner.runner().tuiRunner().dispatch(MouseEvent.scrollDown(60, 10));
        }
        pilot.pause(SETTLE);

        assertFalse(screen().contains("row-01"), screen());
        assertTrue(screen().contains("row-20"), screen());
    }

    @Test
    void aSecondDiffReplacesTheTabOfItsTitleAndAnotherTitleGetsItsOwnTab() {
        show("a.patch", "@@ -1 +1 @@\n-old\n+first-version");
        show("a.patch", "@@ -1 +1 @@\n-old\n+second-version");

        assertTrue(screen().contains("second-version"), screen());
        assertFalse(screen().contains("first-version"), screen());

        show("b.patch", "@@ -1 +1 @@\n-old\n+third-version");
        closeTab();

        assertEquals(main, activeFile());
        assertTrue(screen().contains("a.patch"), screen());
        assertFalse(screen().contains("b.patch"), screen());

        editor.selectTab(1);
        closeTab();

        assertEquals(main, activeFile());
        assertFalse(screen().contains("a.patch"), screen());
        assertFalse(screen().contains("b.patch"), screen());
    }

    @Test
    void aHighlightLeavesTheDiffTabOpenBehindTheFile() {
        show("kept.patch", "@@ -1 +1 @@\n-old\n+new-content");

        highlight("src/Other.java", 5);

        assertEquals(other, activeFile());
        assertTrue(screen().contains("other-line-5"), screen());
        assertTrue(screen().contains("kept.patch"), screen());
    }

    @Test
    void enterAndTheLayoutToggleSayWhatAPushedDiffCannotDo() {
        show("a.patch", "@@ -1 +1 @@\n-old\n+new-content");

        pilot.press(KeyCode.ENTER);
        pilot.pause(SETTLE);

        assertTrue(screen().contains("not bound to a project file"), screen());

        editor.toggleDiffLayout();

        assertEquals("This diff has only the unified layout", editor.status());
    }

    private void highlight(String file, int line) {
        shell.highlight(new ShellHighlightTarget(file, line));
        pilot.pause(SETTLE);
    }

    private void show(String title, String diff) {
        shell.show(new ShellUnifiedDiff(title, diff));
        pilot.pause(SETTLE);
    }

    private void press(char key) {
        pilot.press(key);
        pilot.pause(SETTLE);
    }

    private void closeTab() {
        pilot.press(KeyCode.F4, KeyModifiers.CTRL);
        pilot.pause(SETTLE);
    }

    private Path activeFile() {
        return Path.of(editor.activeDocument().orElseThrow().file());
    }

    private int caretRow() {
        return editor.caretLocation().orElseThrow().line();
    }

    private String screen() {
        CompletableFuture<String> painted = new CompletableFuture<>();
        runner.runner().tuiRunner().runOnRenderThread(() -> painted.complete(paint()));
        return painted.orTimeout(10, TimeUnit.SECONDS).join();
    }

    private String paint() {
        Buffer buffer = Buffer.empty(VIEWPORT);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(shell.themes().engine());
        shell.root().render(Frame.forTesting(buffer), VIEWPORT, context);
        StringBuilder text = new StringBuilder();
        for (int y = 0; y < buffer.height(); y++) {
            for (int x = 0; x < buffer.width(); x++) {
                text.append(buffer.get(x, y).symbol());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private static String numbered(String prefix) {
        return IntStream.rangeClosed(1, 60).mapToObj(line -> prefix + line).collect(Collectors.joining("\n", "", "\n"));
    }

    private static String longDiff() {
        return IntStream.rangeClosed(1, 60).mapToObj(line -> " row-%02d".formatted(line))
                .collect(Collectors.joining("\n", "@@ -1,60 +1,60 @@\n", ""));
    }
}
