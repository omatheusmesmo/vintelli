package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.layout.Size;
import dev.tamboui.toolkit.app.ToolkitTestRunner;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.pilot.Pilot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/**
 * Go to File opened from the focused editor: the typed filter goes to the overlay and never into the document,
 * the first Enter opens the highlighted file and Escape closes the overlay with the editor still focused. The keys
 * go through the real event router, where the focused editor is offered every key before the shell.
 */
class GoToFileFocusShellTest {

    private static final Size SIZE = new Size(120, 40);
    private static final Duration SETTLE = Duration.ofMillis(300);
    private static final String DEMO = "class Demo {\n}\n";
    private static final String CALC = "class Calc {\n}\n";

    @TempDir
    Path project;

    @Test
    void typedFilterStaysInTheOverlayAndNotInTheDocument() throws Exception {
        Harness harness = new Harness();
        try {
            String before = harness.documentText();

            harness.pilot().press('o', KeyModifiers.CTRL);
            harness.pilot().pause(SETTLE);
            harness.type("Calc");

            assertEquals(before, harness.documentText(), "the filter must not be written into the document");
            assertEquals("Calc", harness.search.lastQuery(), "the overlay filter receives the typed text");
        } finally {
            harness.close();
        }
    }

    @Test
    void firstEnterOpensTheHighlightedFile() throws Exception {
        Harness harness = new Harness();
        try {
            harness.pilot().press('o', KeyModifiers.CTRL);
            harness.pilot().pause(SETTLE);
            harness.type("Calc");

            harness.pilot().press(KeyCode.ENTER);
            harness.pilot().pause(SETTLE);

            assertEquals(harness.calc.toRealPath(), Path.of(harness.editor.activeDocument().orElseThrow().file()));
        } finally {
            harness.close();
        }
    }

    @Test
    void escapeClosesTheOverlayAndTheEditorKeepsFocus() throws Exception {
        Harness harness = new Harness();
        try {
            harness.pilot().press('o', KeyModifiers.CTRL);
            harness.pilot().pause(SETTLE);
            harness.pilot().press(KeyCode.ESCAPE);
            harness.pilot().pause(SETTLE);
            String before = harness.documentText();

            harness.pilot().press('x');
            harness.pilot().pause(SETTLE);

            assertFalse(before.contains("x"), "the fixture document has no x");
            assertTrue(harness.documentText().contains("x"), "the editor keeps the keyboard after Escape");
        } finally {
            harness.close();
        }
    }

    private static final class RecordingSearch implements ProjectSearch {

        private final Path calc;
        private final List<String> queries = new CopyOnWriteArrayList<>();

        private RecordingSearch(Path calc) {
            this.calc = calc;
        }

        String lastQuery() {
            return queries.isEmpty() ? null : queries.get(queries.size() - 1);
        }

        @Override
        public SearchTask files(String query, Consumer<List<FileMatch>> results) {
            queries.add(query);
            results.accept(query.isEmpty() ? List.of() : List.of(new FileMatch(calc, 100)));
            return FINISHED;
        }

        @Override
        public SearchTask text(String query, boolean regex, Consumer<List<TextMatch>> results) {
            throw new UnsupportedOperationException("Go to File does not search text");
        }

        @Override
        public List<Path> listFiles() {
            return List.of();
        }
    }

    private static final ProjectSearch.SearchTask FINISHED = new ProjectSearch.SearchTask() {
        @Override
        public void cancel() {
        }

        @Override
        public boolean cancelled() {
            return false;
        }

        @Override
        public CompletionStage<Void> completion() {
            return CompletableFuture.completedFuture(null);
        }
    };

    private final class Harness {

        private final BuiltinEditor editor;
        private final Path calc;
        private final RecordingSearch search;
        private final VintelliShell shell;
        private final ToolkitTestRunner test;

        Harness() throws Exception {
            Path demo = project.resolve("Demo.java");
            Files.writeString(demo, DEMO);
            calc = project.resolve("Calc.java");
            Files.writeString(calc, CALC);
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project, null, themes::editorPalette);
            assertFalse(editor.open(new OpenRequest(demo.toRealPath(), 0)).isFailure());
            search = new RecordingSearch(calc.toRealPath());
            shell = new VintelliShell(ShellConfig.of(List.of(editor), new ShellState(), themes)
                    .withProjectSearch(search));
            test = ToolkitTestRunner.runTest(shell::root, SIZE);
            test.runner().styleEngine(shell.themes().engine());
            test.runner().eventRouter().addGlobalHandler(shell);
            shell.bindQuit(test.runner()::quit);
            pilot().pause(SETTLE);
            editor.requestFocus();
            pilot().pause(SETTLE);
        }

        Pilot pilot() {
            return test.pilot();
        }

        String documentText() {
            return editor.activeDocument().orElseThrow().text();
        }

        void type(String text) {
            text.codePoints().forEach(codePoint -> {
                pilot().press((char) codePoint);
                pilot().pause(SETTLE);
            });
        }

        void close() {
            test.close();
        }
    }
}
