package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import dev.tamboui.style.Color;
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
 * Quick Definition through the assembled shell: Alt+Space draws the declaration in a popup painted like the editor,
 * Escape returns to the same caret and Enter or Ctrl+B opens the declaration.
 */
class QuickDefinitionShellTest {

    private static final Size SIZE = new Size(120, 40);
    private static final Rect VIEWPORT = new Rect(0, 0, SIZE.width(), SIZE.height());
    private static final String MAIN = "class Main {\n    void run() {\n    }\n}\n";
    private static final String TARGET = "class Util {\n\n    void peeked() {\n    }\n}\n";
    private static final int TARGET_LINE = 2;

    @TempDir
    Path project;

    @Test
    void altSpaceDrawsTheDeclarationHighlightedAndEscapeReturnsToTheSameCaret() throws Exception {
        Harness harness = new Harness();

        harness.peek();

        String screen = harness.screen();
        assertTrue(screen.contains("Util.java:3"), screen);
        assertTrue(screen.contains("void peeked()"), screen);
        assertEquals(harness.foreground("void run()", 0), harness.foreground("void peeked()", 0),
                "the keyword has the colour it has in the editor");
        assertNotEquals(harness.foreground("void peeked()", 0), harness.foreground("void peeked()", 5),
                "the source is highlighted");

        harness.press(KeyEvent.ofKey(KeyCode.ESCAPE));

        assertFalse(harness.screen().contains("void peeked()"), "Escape closed the popup");
        assertEquals(harness.mainFile, harness.activeFile());
        assertEquals(1, harness.editor.activeDocument().orElseThrow().line());
    }

    @Test
    void ctrlBInThePopupOpensTheDeclaration() throws Exception {
        Harness harness = new Harness();
        harness.peek();

        harness.press(KeyEvent.ofChar('b', KeyModifiers.CTRL));

        assertEquals(harness.targetFile, harness.activeFile());
        assertEquals(TARGET_LINE, harness.editor.activeDocument().orElseThrow().line());
    }

    @Test
    void aClickOnThePopupKeepsItAndAClickOutsideClosesIt() throws Exception {
        Harness harness = new Harness();
        harness.peek();
        int[] inside = harness.cellOf("void peeked()");

        harness.click(inside[0], inside[1]);
        assertTrue(harness.screen().contains("void peeked()"), "a click on the popup keeps it");

        harness.click(SIZE.width() - 1, SIZE.height() - 1);
        assertFalse(harness.screen().contains("void peeked()"), "a click outside closes it");
    }

    private final class Harness {

        private final BuiltinEditor editor;
        private final VintelliShell shell;
        private final Path mainFile;
        private final Path targetFile;
        private Buffer buffer;

        Harness() throws Exception {
            mainFile = Files.writeString(project.resolve("Main.java"), MAIN).toRealPath();
            targetFile = Files.writeString(project.resolve("Util.java"), TARGET).toRealPath();
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project, null, themes::editorPalette);
            editor.open(new OpenRequest(targetFile, 0));
            editor.open(new OpenRequest(mainFile, 1));
            shell = new VintelliShell(ShellConfig.of(List.of(editor), new ShellState(), themes)
                    .withNavigationProviders(List.of(new FixedDefinition(targetFile))));
            shell.useUiWorkQueue(new UiWorkQueue());
            render();
            editor.requestFocus();
            render();
        }

        void peek() throws InterruptedException {
            press(KeyEvent.ofChar(' ', KeyModifiers.ALT));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!screen().contains("Util.java:3") && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
        }

        Path activeFile() {
            return Path.of(editor.activeDocument().orElseThrow().file());
        }

        void press(KeyEvent key) {
            shell.handle(key);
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

        void click(int x, int y) {
            shell.handle(MouseEvent.press(MouseButton.LEFT, x, y));
            render();
        }

        Color foreground(String needle, int offset) {
            int[] cell = cellOf(needle);
            return buffer.get(cell[0] + offset, cell[1]).style().fg().orElse(null);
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

    private static final class FixedDefinition implements NavigationCapability {

        private final Path target;

        FixedDefinition(Path target) {
            this.target = target;
        }

        @Override
        public CapabilityResult<List<Location>> definition(SourcePosition position) {
            return CapabilityResult.ok(List.of(new Location(target, TARGET_LINE, 9)));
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
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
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
