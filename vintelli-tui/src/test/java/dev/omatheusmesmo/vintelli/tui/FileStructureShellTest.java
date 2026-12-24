package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.Location;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.WorkspaceSymbol;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * File Structure through the assembled shell: Ctrl+F12 lists the nested members of the active file, typing narrows
 * them and Enter or a click moves the caret to the symbol.
 */
class FileStructureShellTest {

    private static final Size SIZE = new Size(120, 40);
    private static final Rect VIEWPORT = new Rect(0, 0, SIZE.width(), SIZE.height());
    private static final String MAIN = "class Main {\n    int total;\n    void alpha() {\n    }\n"
            + "    static class Inner {\n        void beta() {\n        }\n    }\n}\n";
    private static final int CLASS = 5;
    private static final int METHOD = 6;
    private static final int FIELD = 8;

    @TempDir
    Path project;

    @Test
    void ctrlF12ListsTheNestedMembersWithKindNameAndDetail() throws Exception {
        Harness harness = new Harness(outline());

        harness.open();

        String screen = harness.screen();
        assertTrue(screen.contains("File Structure─"), screen);
        assertTrue(screen.matches("(?s).*class {11}Main.*"), screen);
        assertTrue(screen.matches("(?s).*\u2502  field {11}total  : int.*"), screen);
        assertTrue(screen.matches("(?s).*\u2502  method {10}alpha\\(\\)  : void.*"), screen);
        assertTrue(screen.matches("(?s).*\u2502    method {10}beta\\(\\).*"), screen);
    }

    @Test
    void typingNarrowsTheMembersAndEnterMovesTheCaretToTheSymbol() throws Exception {
        Harness harness = new Harness(outline());
        harness.open();

        harness.type("bet");

        String screen = harness.screen();
        assertTrue(screen.contains("beta()"), screen);
        assertTrue(screen.matches("(?s).*class {11}Inner.*"), "the enclosing class stays: " + screen);
        assertFalse(screen.contains("alpha()  : void"), screen);
        assertFalse(screen.contains("total  : int"), screen);

        harness.press(KeyEvent.ofKey(KeyCode.ENTER));

        assertEquals(5, harness.caretLine());
        assertFalse(harness.screen().contains("File Structure─"), "Enter closes the popup");
    }

    @Test
    void theSymbolAroundTheCaretIsSelectedAndTheArrowsMoveFromIt() throws Exception {
        Harness harness = new Harness(outline());
        harness.editor.open(new OpenRequest(harness.main, 2));
        harness.open();

        harness.press(KeyEvent.ofKey(KeyCode.DOWN));
        harness.press(KeyEvent.ofKey(KeyCode.ENTER));

        assertEquals(4, harness.caretLine());
    }

    @Test
    void aClickOnARowMovesTheCaretToItsSymbol() throws Exception {
        Harness harness = new Harness(outline());
        harness.open();
        int[] cell = harness.cellOf("method          beta()");

        harness.click(cell[0], cell[1]);

        assertEquals(5, harness.caretLine());
        assertFalse(harness.screen().contains("File Structure─"), "a click on a row closes the popup");
    }

    @Test
    void escapeClosesThePopupAndKeepsTheCaret() throws Exception {
        Harness harness = new Harness(outline());
        harness.open();
        harness.type("bet");

        harness.press(KeyEvent.ofKey(KeyCode.ESCAPE));

        assertFalse(harness.screen().contains("File Structure─"));
        assertEquals(0, harness.caretLine());
    }

    @Test
    void aFailedOutlineShowsTheReason() throws Exception {
        Harness harness = new Harness(
                CapabilityResult.failed(new CapabilityFailure("LSP unavailable", "server is gone")));

        harness.open();

        assertTrue(harness.screen().contains("LSP unavailable: server is gone"), harness.screen());
    }

    @Test
    void ctrlShiftF12DoesNotOpenThePopup() throws Exception {
        Harness harness = new Harness(outline());

        harness.press(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.of(true, false, true)));

        assertFalse(harness.screen().contains("File Structure─"));
    }

    private static CapabilityResult<List<DocumentSymbol>> outline() {
        DocumentSymbol beta = symbol("beta()", METHOD, 5, 6, "", List.of());
        DocumentSymbol inner = symbol("Inner", CLASS, 4, 7, "", List.of(beta));
        DocumentSymbol total = symbol("total", FIELD, 1, 1, " : int", List.of());
        DocumentSymbol alpha = symbol("alpha()", METHOD, 2, 3, " : void", List.of());
        return CapabilityResult.ok(List.of(symbol("Main", CLASS, 0, 8, "", List.of(total, alpha, inner))));
    }

    private static DocumentSymbol symbol(String name, int kind, int start, int end, String detail,
            List<DocumentSymbol> children) {
        return new DocumentSymbol(name, kind, start, 0, end, 0, start, 0, start, 1, children, detail);
    }

    private final class Harness {

        private final BuiltinEditor editor;
        private final VintelliShell shell;
        private final Path main;
        private Buffer buffer;

        Harness(CapabilityResult<List<DocumentSymbol>> symbols) throws Exception {
            main = Files.writeString(project.resolve("Main.java"), MAIN).toRealPath();
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project, null, themes::editorPalette);
            editor.open(new OpenRequest(main, 0));
            shell = new VintelliShell(ShellConfig.of(List.of(editor), new ShellState(), themes)
                    .withNavigationProviders(List.of(new FixedOutline(symbols))));
            shell.useUiWorkQueue(new UiWorkQueue());
            render();
            editor.requestFocus();
            render();
        }

        void open() throws InterruptedException {
            press(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.CTRL));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (screen().contains("Loading symbols") && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
        }

        void type(String text) {
            text.codePoints().forEach(codePoint -> press(KeyEvent.ofChar(codePoint)));
        }

        int caretLine() {
            return editor.activeDocument().orElseThrow().line();
        }

        void press(KeyEvent key) {
            shell.handle(key);
            render();
        }

        void click(int x, int y) {
            shell.handle(MouseEvent.press(MouseButton.LEFT, x, y));
            render();
        }

        String screen() {
            render();
            StringBuilder text = new StringBuilder();
            for (int y = 0; y < buffer.height(); y++) {
                for (int x = 0; x < buffer.width(); x++) {
                    text.append(buffer.get(x, y).symbol());
                }
                text.append('\n');
            }
            return text.toString();
        }

        int[] cellOf(String needle) {
            for (int y = 0; y < buffer.height(); y++) {
                for (int x = 0; x + needle.length() <= buffer.width(); x++) {
                    StringBuilder found = new StringBuilder();
                    for (int column = x; column < x + needle.length(); column++) {
                        found.append(buffer.get(column, y).symbol());
                    }
                    if (needle.contentEquals(found)) {
                        return new int[] {x, y};
                    }
                }
            }
            throw new AssertionError("not on screen: " + needle);
        }

        private void render() {
            buffer = Buffer.empty(VIEWPORT);
            DefaultRenderContext context = DefaultRenderContext.createEmpty();
            context.setStyleEngine(shell.themes().engine());
            Element root = shell.root();
            root.render(Frame.forTesting(buffer), VIEWPORT, context);
            context.registerElement(root, VIEWPORT);
        }
    }

    private static final class FixedOutline implements NavigationCapability {

        private final CapabilityResult<List<DocumentSymbol>> symbols;

        FixedOutline(CapabilityResult<List<DocumentSymbol>> symbols) {
            this.symbols = symbols;
        }

        @Override
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
            return symbols;
        }

        @Override
        public CapabilityResult<List<Location>> definition(SourcePosition position) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", "not under test"));
        }

        @Override
        public CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", "not under test"));
        }

        @Override
        public CapabilityResult<List<WorkspaceSymbol>> workspaceSymbols(String query) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", "not under test"));
        }

        @Override
        public String identifier() {
            return "fixed";
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }

        @Override
        public String provenance() {
            return "fixed answers";
        }
    }
}
