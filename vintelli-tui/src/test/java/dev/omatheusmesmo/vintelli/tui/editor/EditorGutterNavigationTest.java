package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorGutterNavigationTest {

    private static final Rect AREA = new Rect(0, 0, 60, 12);
    private static final int MARKER_COLUMN = 0;
    private static final int NUMBER_COLUMN = 3;
    private static final int CLASS_ROW = 0;
    private static final int RUN_ROW = 1;
    private static final int FAR_ROW = 50;

    @TempDir Path project;
    private final ShellThemes themes = new ShellThemes("dark", (Path) null);
    private final BlockingQueue<Runnable> deliveries = new LinkedBlockingQueue<>();
    private final List<GutterNavigationController.Marker> opened = new ArrayList<>();
    private final Hierarchy provider = new Hierarchy();
    private String previousIconMode;

    @BeforeEach
    void pinNonAsciiGlyphs() {
        previousIconMode = System.getProperty(IconMode.CONFIG_PROPERTY);
        System.setProperty(IconMode.CONFIG_PROPERTY, "nerd");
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
    void anOverridingMethodIsMarkedUpAndAnImplementedOneDown() throws Exception {
        provider.supers = List.of(location("Base.java", 2));
        BuiltinEditor editor = open();

        Buffer up = settle(editor, 2);

        assertEquals("↑", symbol(up, RUN_ROW));

        provider.supers = List.of();
        provider.implementations = List.of(location("One.java", 1), location("Two.java", 1));
        editor.document().replaceText(source() + " ");
        Buffer down = settle(editor, 2);

        assertEquals("↓", symbol(down, RUN_ROW));
    }

    @Test
    void bothDirectionsShareOneMarkerInTheAsciiIconMode() throws Exception {
        System.setProperty(IconMode.CONFIG_PROPERTY, "ascii");
        provider.supers = List.of(location("Base.java", 2));
        provider.implementations = List.of(location("One.java", 1));
        BuiltinEditor editor = open();

        Buffer buffer = settle(editor, 2);

        assertEquals("x", symbol(buffer, RUN_ROW));
    }

    @Test
    void theDeclarationItselfIsNotAnImplementation() throws Exception {
        BuiltinEditor editor = open();
        provider.implementations = List.of(new NavigationCapability.Location(
                Path.of(editor.document().file().toString()), RUN_ROW, 9));

        Buffer buffer = settle(editor, 2);

        assertEquals(" ", symbol(buffer, RUN_ROW));
    }

    @Test
    void theMarkerColumnNavigatesAndTheLineNumberColumnTogglesABreakpointThatThenWins() throws Exception {
        provider.supers = List.of(location("Base.java", 2));
        BuiltinEditor editor = open();
        settle(editor, 2);

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, MARKER_COLUMN, RUN_ROW));

        assertEquals(1, opened.size(), "a press on the marker follows it");
        assertTrue(editor.breakpoints(editor.document()).isEmpty(), "and sets no breakpoint");

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, NUMBER_COLUMN, RUN_ROW));
        Buffer withBreakpoint = render(editor);

        assertTrue(editor.breakpoints(editor.document()).containsKey(RUN_ROW));
        assertEquals("◌", symbol(withBreakpoint, RUN_ROW), "the breakpoint wins over the navigation marker");

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, MARKER_COLUMN, RUN_ROW));

        assertTrue(editor.breakpoints(editor.document()).isEmpty(), "the breakpoint column still toggles");
        assertEquals(1, opened.size());
    }

    @Test
    void rowsOffScreenAreNotLookedUpUntilTheyScrollIntoView() throws Exception {
        BuiltinEditor editor = open();

        settle(editor, 2);

        assertNull(deliveries.poll(200, TimeUnit.MILLISECONDS), "nothing else was asked");
        assertTrue(provider.rows.stream().allMatch(row -> row < AREA.height()), provider.rows.toString());

        editor.document().goTo(FAR_ROW, 0);
        render(editor);
        deliverNext();

        assertTrue(provider.rows.contains(FAR_ROW), provider.rows.toString());
    }

    @Test
    void anUnchangedFileIsNotAskedAgainAndAnEditDropsTheMarkers() throws Exception {
        provider.supers = List.of(location("Base.java", 2));
        BuiltinEditor editor = open();
        settle(editor, 2);
        render(editor);

        assertNull(deliveries.poll(200, TimeUnit.MILLISECONDS));
        assertEquals(1, provider.outlines.get());

        editor.document().replaceText(source() + " ");
        Buffer stale = render(editor);

        assertEquals(" ", symbol(stale, RUN_ROW), "the marker of the old text is gone at once");
        deliverNext();
        deliverNext();
        assertEquals(2, provider.outlines.get());
    }

    private String source() {
        List<String> lines = new ArrayList<>(List.of("class Worker implements Runnable {", "    public void run() {",
                "    }"));
        while (lines.size() < FAR_ROW) {
            lines.add("");
        }
        lines.add("    public void far() {");
        lines.add("    }");
        lines.add("}");
        return String.join("\n", lines) + "\n";
    }

    private BuiltinEditor open() throws IOException {
        Path file = project.toRealPath().resolve("Worker.java");
        Files.writeString(file, source());
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.attachGutterNavigation(new GutterNavigationController(() -> provider, editor, deliveries::add,
                opened::add, Duration.ZERO, new AtomicLong()::get));
        editor.open(new OpenRequest(file, 0));
        return editor;
    }

    private Buffer settle(BuiltinEditor editor, int answers) throws InterruptedException {
        render(editor);
        for (int answer = 0; answer < answers; answer++) {
            deliverNext();
        }
        return render(editor);
    }

    private void deliverNext() throws InterruptedException {
        Runnable delivery = deliveries.poll(5, TimeUnit.SECONDS);
        assertNotNull(delivery, "a lookup reached the render thread");
        delivery.run();
    }

    private Buffer render(BuiltinEditor editor) {
        Buffer buffer = Buffer.empty(AREA);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(themes.engine());
        editor.element().render(Frame.forTesting(buffer), AREA, context);
        return buffer;
    }

    private static String symbol(Buffer buffer, int row) {
        return buffer.get(MARKER_COLUMN, row).symbol();
    }

    private NavigationCapability.Location location(String file, int line) {
        return new NavigationCapability.Location(project.resolve(file), line, 0);
    }

    private static final class Hierarchy implements NavigationCapability {

        private final AtomicInteger outlines = new AtomicInteger();
        private final List<Integer> rows = new CopyOnWriteArrayList<>();
        private volatile List<Location> supers = List.of();
        private volatile List<Location> implementations = List.of();

        @Override
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
            outlines.incrementAndGet();
            DocumentSymbol run = new DocumentSymbol("run()", 6, RUN_ROW, 4, 2, 5, RUN_ROW, 16, RUN_ROW, 19,
                    List.of());
            DocumentSymbol far = new DocumentSymbol("far()", 6, FAR_ROW, 4, 51, 5, FAR_ROW, 16, FAR_ROW, 19,
                    List.of());
            return CapabilityResult.ok(List.of(new DocumentSymbol("Worker", 5, CLASS_ROW, 0, 52, 1, CLASS_ROW, 6,
                    CLASS_ROW, 12, List.of(run, far))));
        }

        @Override
        public CapabilityResult<List<Location>> superTypes(SourcePosition position) {
            rows.add(position.line());
            return CapabilityResult.ok(List.of());
        }

        @Override
        public CapabilityResult<List<Location>> superMethods(SourcePosition type, MethodSignature method) {
            return CapabilityResult.ok(method.name().equals("run") ? supers : List.of());
        }

        @Override
        public CapabilityResult<List<Location>> implementations(SourcePosition position) {
            rows.add(position.line());
            return CapabilityResult.ok(position.line() == RUN_ROW ? implementations : List.of());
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
            return "hierarchy";
        }

        @Override
        public String provenance() {
            return "test";
        }
    }
}
