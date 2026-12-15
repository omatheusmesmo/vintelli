package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Size;
import dev.tamboui.terminal.TestBackend;
import dev.tamboui.toolkit.app.ToolkitPilot;
import dev.tamboui.toolkit.app.ToolkitRunner;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.pilot.Pilot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Overlays opened while the editor has the focus take the typed text: the characters reach the overlay filter and
 * never the document. The keys go through the real event router, where the focused editor is offered every key
 * before the shell, and the frame is read back to see the filter drawn by each overlay.
 */
class OverlayTypedInputShellTest {

    private static final Size SIZE = new Size(120, 40);
    private static final Duration STARTUP = Duration.ofMillis(100);
    private static final Duration SETTLE = Duration.ofMillis(300);
    private static final String DEMO = "class Demo {\n}\n";
    private static final String CALC = "class Calc {\n}\n";
    private static final String FILTER = "zq";
    private static final String FILTER_ROW = "> " + FILTER;

    @TempDir
    Path project;

    @Test
    void commandPaletteTypedFilterStaysOutOfTheDocumentAndEscapeHandsTheKeysBackToTheEditor() throws Exception {
        try (Harness harness = new Harness()) {
            String before = harness.documentText();

            harness.press('p', KeyModifiers.CTRL);
            harness.type(FILTER);

            assertEquals(before, harness.documentText(), "the filter must not be written into the document");
            assertTrue(harness.screen().contains(FILTER_ROW), "the palette filter receives the typed text");

            harness.press(KeyCode.ESCAPE);
            assertFalse(harness.screen().contains(FILTER_ROW), "Escape closes the palette");
            harness.press('x', KeyModifiers.NONE);
            assertTrue(harness.documentText().contains("x"), "the editor keeps the keyboard after Escape");
        }
    }

    @Test
    void goToClassTypedFilterStaysOutOfTheDocument() throws Exception {
        try (Harness harness = new Harness()) {
            String before = harness.documentText();

            harness.press('n', KeyModifiers.CTRL);
            harness.type(FILTER);

            assertEquals(before, harness.documentText(), "the filter must not be written into the document");
            assertTrue(harness.screen().contains("> " + FILTER), "the Go to Class filter receives the typed text");
        }
    }

    @Test
    void goToSymbolTypedFilterStaysOutOfTheDocument() throws Exception {
        try (Harness harness = new Harness()) {
            String before = harness.documentText();

            harness.press('N', KeyModifiers.of(true, true, true));
            harness.type(FILTER);

            assertEquals(before, harness.documentText(), "the filter must not be written into the document");
            assertTrue(harness.screen().contains(FILTER_ROW), "the Go to Symbol filter receives the typed text");
        }
    }

    @Test
    void recentLocationsTypedFilterStaysOutOfTheDocument() throws Exception {
        try (Harness harness = new Harness()) {
            harness.type("a");
            String before = harness.documentText();

            harness.press('p', KeyModifiers.CTRL);
            harness.type("recent locations");
            harness.press(KeyCode.ENTER);
            harness.type(FILTER);

            assertEquals(before, harness.documentText(), "the filter must not be written into the document");
            assertTrue(harness.screen().contains(FILTER_ROW), "the Recent Locations filter receives the typed text");
        }
    }

    @Test
    void downAndEscapeWhileTheBreadcrumbBarIsFocusedActOnTheOpenPalette() throws Exception {
        try (Harness harness = new Harness()) {
            harness.press(KeyCode.HOME, KeyModifiers.ALT);
            harness.press('p', KeyModifiers.CTRL);
            harness.type(FILTER);
            assertTrue(harness.screen().contains(FILTER_ROW), "the palette opens over the focused bar");

            harness.press(KeyCode.DOWN);
            harness.press(KeyCode.ESCAPE);

            assertFalse(harness.screen().contains(FILTER_ROW),
                    "Down and Escape must reach the palette, not the breadcrumb bar");
        }
    }

    @Test
    void enterWhileTheBreadcrumbBarIsFocusedRunsThePaletteAction() throws Exception {
        try (Harness harness = new Harness()) {
            String before = harness.documentText();
            harness.press(KeyCode.HOME, KeyModifiers.ALT);
            harness.press('p', KeyModifiers.CTRL);
            harness.type("Recent Locations");

            harness.press(KeyCode.ENTER);
            harness.type(FILTER);

            assertEquals(before, harness.documentText(), "the typed text must not reach the document");
            assertTrue(harness.screen().contains(FILTER_ROW), "the overlay Enter opened takes the typed text");
        }
    }

    private static String text(Buffer buffer) {
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < buffer.height(); row++) {
            for (int column = 0; column < buffer.width(); column++) {
                text.append(buffer.get(column, row).symbol());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private final class Harness implements AutoCloseable {

        private final BuiltinEditor editor;
        private final Thread renderThread;
        private final AtomicReference<String> rendered = new AtomicReference<>("");
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final ToolkitRunner runner;
        private final Pilot pilot;

        Harness() throws Exception {
            Path demo = project.resolve("Demo.java");
            Files.writeString(demo, DEMO);
            Path calc = project.resolve("Calc.java");
            Files.writeString(calc, CALC);
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project, null, themes::editorPalette);
            assertFalse(editor.open(new OpenRequest(demo.toRealPath(), 0)).isFailure());
            assertFalse(editor.open(new OpenRequest(calc.toRealPath(), 0)).isFailure());
            VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(editor), new ShellState(), themes));
            TestBackend backend = new TestBackend(SIZE.width(), SIZE.height());
            TuiConfig config = TuiConfig.builder()
                    .rawMode(false)
                    .alternateScreen(false)
                    .hideCursor(false)
                    .mouseCapture(true)
                    .shutdownHook(false)
                    .pollTimeout(Duration.ofMillis(10))
                    .noTick()
                    .backend(backend)
                    .build();
            runner = ToolkitRunner.builder()
                    .config(config)
                    .styleEngine(shell.themes().engine())
                    .postRenderProcessor((frame, elements, styles, focus, elapsed) ->
                            rendered.set(text(frame.buffer())))
                    .build();
            runner.eventRouter().addGlobalHandler(shell);
            shell.bindQuit(runner::quit);
            renderThread = new Thread(() -> {
                try {
                    runner.run(shell::root);
                } catch (Throwable problem) {
                    failure.set(problem);
                }
            }, "overlay-typed-input-shell-test");
            renderThread.setDaemon(true);
            renderThread.start();
            pilot = new ToolkitPilot(runner, backend);
            pilot.pause(STARTUP);
            pilot.pause(SETTLE);
            editor.requestFocus();
            pilot.pause(SETTLE);
        }

        String documentText() {
            return editor.activeDocument().orElseThrow().text();
        }

        String screen() {
            Throwable problem = failure.get();
            if (problem != null) {
                throw new AssertionError("TUI render thread failed", problem);
            }
            return rendered.get();
        }

        void press(char key, KeyModifiers modifiers) {
            pilot.press(key, modifiers);
            pilot.pause(SETTLE);
        }

        void press(KeyCode key) {
            pilot.press(key);
            pilot.pause(SETTLE);
        }

        void press(KeyCode key, KeyModifiers modifiers) {
            pilot.press(key, modifiers);
            pilot.pause(SETTLE);
        }

        void type(String text) {
            text.codePoints().forEach(codePoint -> {
                pilot.press((char) codePoint);
                pilot.pause(SETTLE);
            });
        }

        @Override
        public void close() throws InterruptedException {
            runner.quit();
            renderThread.join(SETTLE.toMillis() * 10);
        }
    }
}
