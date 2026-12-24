package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The gutter navigation markers through the assembled shell: a click on the marker opens the navigation popup, or the
 * source of a declaration that is not a file.
 */
class GutterNavigationShellTest {

    private static final Size SIZE = new Size(140, 40);
    private static final Rect VIEWPORT = new Rect(0, 0, SIZE.width(), SIZE.height());
    private static final String MAIN = "interface Job {\n    void run();\n}\n";
    private static final int MARKER_OFFSET = 9;
    private static final String LIBRARY = "public interface Runnable {\n    public abstract void run();\n}\n";

    @TempDir
    Path project;
    private String previousIconMode;

    @BeforeEach
    void pinAsciiGlyphs() {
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
    void aClickOnTheDownMarkerListsBothImplementations() throws Exception {
        Path first = Files.writeString(project.resolve("FirstJob.java"), "class FirstJob {}\n").toRealPath();
        Path second = Files.writeString(project.resolve("SecondJob.java"), "class SecondJob {}\n").toRealPath();
        Harness harness = new Harness(new Fixed(List.of(), List.of(
                new NavigationCapability.Location(first, 0, 6), new NavigationCapability.Location(second, 0, 6)),
                true));

        harness.clickMarker("v");

        String screen = harness.screen();
        assertTrue(screen.contains("Choose Implementation"), screen);
        assertTrue(screen.contains("FirstJob.java"), screen);
        assertTrue(screen.contains("SecondJob.java"), screen);
    }

    @Test
    void aClickOnTheUpMarkerShowsTheSourceOfALibraryDeclaration() throws Exception {
        Harness harness = new Harness(new Fixed(List.of(library()), List.of(), true));

        harness.clickMarker("^");

        harness.await("public abstract void run()");
    }

    @Test
    void aLibraryDeclarationWithoutSourceSaysSoInTheStatusLine() throws Exception {
        Harness harness = new Harness(new Fixed(List.of(library()), List.of(), false));

        harness.clickMarker("^");

        harness.await("cannot read Runnable.class");
    }

    private static NavigationCapability.Location library() {
        return new NavigationCapability.Location(Path.of("Runnable.class"), 1, 25,
                "jdt://contents/java.base/java/lang/Runnable.class?=x");
    }

    private final class Harness {

        private final BuiltinEditor editor;
        private final VintelliShell shell;
        private Buffer buffer;

        Harness(NavigationCapability provider) throws Exception {
            Path main = Files.writeString(project.resolve("Job.java"), MAIN).toRealPath();
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project, null, themes::editorPalette);
            editor.open(new OpenRequest(main, 0));
            shell = new VintelliShell(ShellConfig.of(List.of(editor), new ShellState(), themes)
                    .withNavigationProviders(List.of(provider)));
            shell.useUiWorkQueue(new UiWorkQueue());
            render();
            editor.requestFocus();
            render();
        }

        void clickMarker(String glyph) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                render();
                int[] declaration = cellOf("void run()");
                int marker = declaration[0] - MARKER_OFFSET;
                if (glyph.equals(buffer.get(marker, declaration[1]).symbol())) {
                    shell.handle(MouseEvent.press(MouseButton.LEFT, marker, declaration[1]));
                    render();
                    return;
                }
                Thread.sleep(10);
            }
            throw new AssertionError("no " + glyph + " marker:\n" + screen());
        }

        void await(String text) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!screen().contains(text) && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            String screen = screen();
            assertTrue(screen.contains(text), screen);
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

        private int[] cellOf(String needle) {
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

    private static final class Fixed implements NavigationCapability {

        private final List<Location> supers;
        private final List<Location> implementations;
        private final boolean sources;

        Fixed(List<Location> supers, List<Location> implementations, boolean sources) {
            this.supers = supers;
            this.implementations = implementations;
            this.sources = sources;
        }

        @Override
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
            DocumentSymbol run = new DocumentSymbol("run()", 6, 1, 4, 1, 15, 1, 9, 1, 12, List.of());
            return CapabilityResult.ok(List.of(new DocumentSymbol("Job", 11, 0, 0, 2, 1, 0, 10, 0, 13,
                    List.of(run))));
        }

        @Override
        public CapabilityResult<List<Location>> superTypes(SourcePosition position) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public CapabilityResult<List<Location>> superMethods(SourcePosition type, MethodSignature method) {
            return CapabilityResult.ok(supers);
        }

        @Override
        public CapabilityResult<List<Location>> implementations(SourcePosition position) {
            return CapabilityResult.ok(position.line() == 1 ? implementations : List.of());
        }

        @Override
        public CapabilityResult<String> externalSource(Location location) {
            return sources ? CapabilityResult.ok(LIBRARY)
                    : CapabilityResult.failed(new CapabilityFailure("no source", "none"));
        }

        @Override
        public CapabilityResult<List<Location>> definition(SourcePosition position) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public CapabilityResult<List<WorkspaceSymbol>> workspaceSymbols(String query) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }

        @Override
        public String identifier() {
            return "fixed";
        }

        @Override
        public String provenance() {
            return "test";
        }
    }
}
