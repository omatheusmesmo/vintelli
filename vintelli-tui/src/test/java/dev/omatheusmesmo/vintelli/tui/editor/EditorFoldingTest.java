package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Severity;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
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
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorFoldingTest {

    private static final String SOURCE = """
            class A {
                /**
                 * Runs it. Then more.
                 */
                void run() {
                    int a = 1;
                    a++;
                }

                int tail;
            }
            """;
    private static final int METHOD = 4;
    private static final int FOLD_COLUMN = 4;

    @TempDir
    Path project;

    private String icons;

    @BeforeEach
    void pinIcons() {
        icons = System.getProperty("vintelli.icons");
        System.setProperty("vintelli.icons", "nerd");
    }

    @AfterEach
    void restoreIcons() {
        if (icons == null) {
            System.clearProperty("vintelli.icons");
        } else {
            System.setProperty("vintelli.icons", icons);
        }
    }

    private Path write(String name, String text) throws IOException {
        Path file = project.resolve(name);
        Files.writeString(file, text);
        return file;
    }

    private BuiltinEditor open(String name, String text) throws IOException {
        ShellThemes themes = new ShellThemes("dark", (Path) null);
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new OpenRequest(write(name, text), 0));
        return editor;
    }

    private static Buffer render(BuiltinEditor editor) {
        Rect area = new Rect(0, 0, 60, 16);
        Buffer buffer = Buffer.empty(area);
        editor.element().render(Frame.forTesting(buffer), area, DefaultRenderContext.createEmpty());
        return buffer;
    }

    private static String row(Buffer buffer, int y) {
        StringBuilder text = new StringBuilder();
        for (int x = 0; x < buffer.width(); x++) {
            text.append(buffer.get(x, y).symbol());
        }
        return text.toString().stripTrailing();
    }

    private static String text(BuiltinEditor editor) {
        return editor.activeDocument().orElseThrow().text();
    }

    @Test
    void theCaretSkipsAFoldedRegionTypingInsideUnfoldsItAndUndoRestoresTheText() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        assertTrue(editor.document().toggleFoldAt(METHOD));
        editor.document().position(3, 4);

        editor.handleKey(KeyEvent.ofKey(KeyCode.DOWN));
        assertEquals(METHOD, editor.document().row());
        editor.handleKey(KeyEvent.ofKey(KeyCode.DOWN));
        assertEquals(8, editor.document().row(), "the hidden rows are skipped");

        editor.document().position(METHOD, 9);
        assertTrue(editor.document().isFolded(METHOD), "the signature is visible");
        editor.handleKey(KeyEvent.ofChar('x'));

        assertFalse(editor.document().isFolded(METHOD), "typing on the folded row unfolds it");
        assertEquals(SOURCE.replace("void run", "void xrun"), text(editor));
        assertTrue(editor.undo());
        assertEquals(SOURCE, text(editor));
    }

    @Test
    void anEditOutsideAFoldedRegionKeepsItFoldedAndSavesTheWholeText() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        editor.document().toggleFoldAt(METHOD);
        editor.document().position(9, 4);

        editor.handleKey(KeyEvent.ofKey(KeyCode.ENTER));

        assertTrue(editor.document().isFolded(METHOD));
        assertFalse(editor.save().isFailure());
        assertEquals(text(editor), Files.readString(project.resolve("A.java")));
        assertTrue(text(editor).contains("int a = 1;"));
    }

    @Test
    void insertingLinesAboveAFoldedRegionMovesTheFoldWithIt() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        editor.document().toggleFoldAt(METHOD);
        editor.document().position(0, 0);

        editor.insert("// one\n// two\n");

        assertTrue(editor.document().isFolded(METHOD + 2));
    }

    @Test
    void foldedRowsShowThePlaceholderTheGlyphsAndTheNextLineNumber() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        Buffer open = render(editor);
        assertTrue(row(open, 0).startsWith("   1\u25be class A {"), row(open, 0));
        assertTrue(row(open, METHOD).startsWith("   5\u25be"), row(open, METHOD));

        editor.document().toggleFoldAt(1);
        editor.document().toggleFoldAt(METHOD);
        Buffer folded = render(editor);

        assertTrue(row(folded, 1).startsWith("   2\u25b8     /** Runs it... */"), row(folded, 1));
        assertTrue(row(folded, 2).startsWith("   5\u25b8     void run() {...}"), row(folded, 2));
        assertTrue(row(folded, 3).startsWith("   9"), row(folded, 3));
    }

    @Test
    void asciiIconsUsePlusAndMinus() throws IOException {
        System.setProperty("vintelli.icons", "ascii");
        BuiltinEditor editor = open("A.java", SOURCE);
        assertTrue(row(render(editor), METHOD).startsWith("   5-"));

        editor.document().toggleFoldAt(METHOD);

        assertTrue(row(render(editor), METHOD).startsWith("   5+"));
    }

    @Test
    void breakpointsDiagnosticsAndTheExecutionLineInsideAFoldShowOnItsRow() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        editor.toggleBreakpoint(5);
        editor.document().toggleFoldAt(METHOD);
        assertTrue(row(render(editor), METHOD).startsWith("\u25cc  5\u25b8"), row(render(editor), METHOD));

        editor.updateExecutionLocation(new DebugCapability.DebugFrame("main",
                project.resolve("A.java").toString(), 7, 1));
        assertTrue(editor.document().toggleFoldAt(METHOD));
        assertTrue(row(render(editor), METHOD).startsWith("\u25cc\u25b6 5\u25b8"), row(render(editor), METHOD));

        BuiltinEditor other = open("B.java", SOURCE);
        other.setDiagnostics(List.of(new Diagnostic(project.resolve("B.java"), 6, 0, 6, 1, Severity.ERROR, "test",
                "broken", false)));
        other.document().toggleFoldAt(METHOD);
        assertTrue(row(render(other), METHOD).startsWith("!  5\u25b8"), row(render(other), METHOD));
    }

    @Test
    void jumpingIntoAFoldedRegionUnfoldsIt() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        editor.document().toggleFoldAt(METHOD);
        editor.goToLine(6, 1);
        assertFalse(editor.document().isFolded(METHOD), "Go to Line");

        editor.document().toggleFoldAt(METHOD);
        editor.open(new OpenRequest(project.resolve("A.java"), 6));
        assertFalse(editor.document().isFolded(METHOD), "Go to Definition opens at a line");

        editor.setDiagnostics(List.of(new Diagnostic(project.resolve("A.java"), 5, 8, 5, 9, Severity.ERROR, "test",
                "broken", false)));
        editor.document().toggleFoldAt(METHOD);
        assertTrue(editor.jumpToDiagnostic(0));
        assertFalse(editor.document().isFolded(METHOD), "Next Problem");
    }

    @Test
    void theFoldColumnTogglesTheFoldAndTheMarkerColumnStillTogglesABreakpoint() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        render(editor);

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, FOLD_COLUMN, METHOD));
        assertTrue(editor.document().isFolded(METHOD));
        assertTrue(editor.breakpoints(editor.document()).isEmpty());

        render(editor);
        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, 0, METHOD));
        assertTrue(editor.breakpoints(editor.document()).containsKey(METHOD));
        assertTrue(editor.document().isFolded(METHOD));
    }

    @Test
    void clickingThePlaceholderUnfolds() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        editor.document().toggleFoldAt(METHOD);
        Buffer folded = render(editor);
        int x = row(folded, METHOD).indexOf("{...}") + 1;

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, x, METHOD));

        assertFalse(editor.document().isFolded(METHOD));
    }

    @Test
    void foldCommandsWorkAtTheCaretAndOnEverything() throws IOException {
        BuiltinEditor editor = open("A.java", SOURCE);
        editor.document().position(5, 8);

        assertTrue(editor.fold());
        assertTrue(editor.document().isFolded(METHOD));
        assertEquals(METHOD, editor.document().row(), "the caret leaves the hidden rows");
        assertTrue(editor.unfold());
        assertTrue(editor.foldAll());
        assertTrue(editor.document().isFolded(0));
        assertTrue(editor.unfoldAll());
        assertFalse(editor.document().isFolded(0));
        assertEquals(SOURCE, text(editor));
    }

    @Test
    void bracesInStringsAndCommentsDoNotFoldAndElseKeepsItsOwnRow() throws IOException {
        BuiltinEditor editor = open("C.java", """
                void f() {
                    String s = "{";
                    // }
                    if (a) {
                        b();
                    } else {
                        c();
                    }
                }
                """);

        assertEquals(List.of(0, 3, 5), List.copyOf(editor.document().foldRegions().keySet()));
        assertEquals(4, editor.document().foldRegions().get(3).end());
        assertEquals(8, editor.document().foldRegions().get(0).end());
    }

    @Test
    void rangesFromAServerFoldTextTheScanDoesNotKnow() throws Exception {
        BuiltinEditor editor = open("a.py", "def f():\n    a\n    b\n");
        assertTrue(editor.document().foldRegions().isEmpty());
        CountDownLatch delivered = new CountDownLatch(1);
        FoldingCapability server = new FoldingCapability() {
            @Override
            public CapabilityResult<List<FoldRange>> foldingRanges(Path file, String content) {
                return CapabilityResult.ok(List.of(new FoldRange(0, 2, Kind.REGION)));
            }

            @Override
            public String identifier() {
                return "twin";
            }

            @Override
            public String provenance() {
                return "test";
            }

            @Override
            public ProviderHealth health() {
                return ProviderHealth.available();
            }
        };
        FoldingController controller = new FoldingController(() -> server, editor, update -> {
            update.run();
            delivered.countDown();
        }, Duration.ZERO);

        controller.observe(editor.document());

        assertTrue(delivered.await(10, TimeUnit.SECONDS));
        assertTrue(editor.document().toggleFoldAt(0));
        assertTrue(row(render(editor), 0).contains("def f(): ..."));
    }
}
