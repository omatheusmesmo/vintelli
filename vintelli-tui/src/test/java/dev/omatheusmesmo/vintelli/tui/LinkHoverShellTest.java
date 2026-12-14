package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.HoverCapability;
import dev.omatheusmesmo.vintelli.api.capability.HoverCapability.Documentation;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.editor.CompletionSite;
import dev.omatheusmesmo.vintelli.tui.editor.QuickDocumentationFixtures;
import dev.omatheusmesmo.vintelli.tui.keymap.Keymap;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.style.Modifier;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The Ctrl+hover link through the assembled shell. A motion with Ctrl over an identifier underlines it and shows the
 * first line of its documentation; a motion without Ctrl leaves the editor as it was. The screen is read by rendering
 * the shell offline, so the underline is checked on the cells that carry it.
 */
class LinkHoverShellTest {

    private static final Size SIZE = new Size(120, 40);
    private static final Rect VIEWPORT = new Rect(0, 0, SIZE.width(), SIZE.height());
    private static final Duration ANSWER_WAIT = Duration.ofSeconds(10);
    private static final Duration PAST_DEBOUNCE = Duration.ofMillis(900);
    private static final String SOURCE = "class Demo {\n    void m() {\n        length();\n    }\n}\n";
    private static final String CALL = "length();";
    private static final String SIGNATURE = "```java\nint String.length()\n```\n---\nReturns the length of this string.\n";
    private static final String SUMMARY = "int String.length()";

    @TempDir
    Path project;

    @Test
    void ctrlMotionOverASymbolUnderlinesItAndShowsItsSummary() throws Exception {
        QuickDocumentationFixtures.Provider provider = documented(SIGNATURE);
        Harness harness = new Harness("Underline.java", provider);
        int[] symbol = harness.find(CALL);
        CompletionSite caret = harness.caret();

        harness.move(symbol[0] + 2, symbol[1], KeyModifiers.CTRL);

        assertTrue(harness.awaitScreen(SUMMARY).contains(SUMMARY), "the one-line summary is drawn beside the symbol");
        assertTrue(harness.underlined(symbol[0], symbol[1], "length".length()), "the symbol carries the link underline");
        assertEquals(List.of("2:10"), provider.positions(), "the provider is asked at the pointer position");
        assertEquals(caret, harness.caret(), "hovering leaves the caret where it was");
    }

    @Test
    void motionWithoutCtrlDoesNothing() throws Exception {
        QuickDocumentationFixtures.Provider provider = documented(SIGNATURE);
        Harness harness = new Harness("Plain.java", provider);
        int[] symbol = harness.find(CALL);

        harness.move(symbol[0] + 2, symbol[1], KeyModifiers.NONE);
        Thread.sleep(PAST_DEBOUNCE.toMillis());

        assertTrue(provider.positions().isEmpty(), "a motion without Ctrl asks no documentation");
        assertFalse(harness.underlined(symbol[0], symbol[1], "length".length()), "nothing is underlined");
        assertFalse(harness.screen().contains(SUMMARY), harness.screen());
    }

    @Test
    void aPlainMotionAfterCtrlClearsTheUnderlineAndTheSummary() throws Exception {
        Harness harness = new Harness("Clear.java", documented(SIGNATURE));
        int[] symbol = harness.find(CALL);
        harness.move(symbol[0] + 2, symbol[1], KeyModifiers.CTRL);
        harness.awaitScreen(SUMMARY);

        harness.move(symbol[0] + 2, symbol[1], KeyModifiers.NONE);

        assertFalse(harness.underlined(symbol[0], symbol[1], "length".length()), "the underline is cleared");
        assertFalse(harness.screen().contains(SUMMARY), harness.screen());
    }

    private static QuickDocumentationFixtures.Provider documented(String markdown) {
        return new QuickDocumentationFixtures.Provider(CapabilityResult.ok(new Documentation(markdown)));
    }

    /**
     * A shell that receives mouse events directly and is rendered offline to read the screen.
     */
    private final class Harness {

        private final BuiltinEditor editor;
        private final VintelliShell shell;

        Harness(String name, QuickDocumentationFixtures.Provider provider) throws Exception {
            Path file = project.resolve(name);
            Files.writeString(file, SOURCE);
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project, null, themes::editorPalette);
            editor.open(new OpenRequest(file.toRealPath(), 2));
            List<ToolWindow> windows = new ArrayList<>(new ToolWindowRegistry(List.of(
                    new RunToolWindow(() -> themes), new TerminalToolWindow(() -> themes),
                    new ProblemsToolWindow(() -> themes))).toolWindows());
            windows.add(editor);
            List<ToolWindow> toolWindows = new ToolWindowRegistry(windows).toolWindows();
            ShellConfig config = new ShellConfig(toolWindows, new ShellState(),
                    () -> Keymap.defaultKeymap(toolWindows), themes, null, List.of(),
                    QuickDocumentationFixtures.registryWith(CapabilitySelection.selected(CapabilityType.HOVER,
                            (HoverCapability) provider)),
                    List.of(), false, toolWindows, null, null, IdeaStatusBadge.absent(), null, false);
            shell = new VintelliShell(config);
            shell.useUiWorkQueue(new UiWorkQueue());
            render();
            editor.requestFocus();
            render();
        }

        void move(int x, int y, KeyModifiers modifiers) {
            shell.handle(new MouseEvent(MouseEventKind.MOVE, MouseButton.NONE, x, y, modifiers));
            render();
        }

        CompletionSite caret() {
            return editor.completionSite().orElseThrow();
        }

        String screen() {
            return text(render());
        }

        String awaitScreen(String expected) throws InterruptedException {
            long deadline = System.nanoTime() + ANSWER_WAIT.toNanos();
            String screen = screen();
            while (!screen.contains(expected) && System.nanoTime() < deadline) {
                Thread.sleep(20);
                screen = screen();
            }
            return screen;
        }

        int[] find(String text) {
            String[] rows = screen().split("\n", -1);
            for (int y = 0; y < rows.length; y++) {
                int x = rows[y].indexOf(text);
                if (x >= 0) {
                    return new int[] {x, y};
                }
            }
            throw new AssertionError("the text is not drawn: " + text);
        }

        boolean underlined(int x, int y, int count) {
            Buffer buffer = render();
            for (int index = 0; index < count; index++) {
                if (!buffer.get(x + index, y).style().addModifiers().contains(Modifier.UNDERLINED)) {
                    return false;
                }
            }
            return true;
        }

        private Buffer render() {
            Buffer buffer = Buffer.empty(VIEWPORT);
            DefaultRenderContext context = DefaultRenderContext.createEmpty();
            context.setStyleEngine(shell.themes().engine());
            Element root = shell.root();
            root.render(Frame.forTesting(buffer), VIEWPORT, context);
            context.registerElement(root, VIEWPORT);
            return buffer;
        }

        private String text(Buffer buffer) {
            StringBuilder text = new StringBuilder();
            for (int y = 0; y < buffer.height(); y++) {
                for (int x = 0; x < buffer.width(); x++) {
                    text.append(buffer.get(x, y).symbol());
                }
                text.append('\n');
            }
            return text.toString();
        }
    }
}
