package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.CallSite;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityStatus;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.ReadFileCapability;
import dev.omatheusmesmo.vintelli.api.capability.RunCapability;
import dev.omatheusmesmo.vintelli.api.capability.TerminalCapability;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CallHierarchyToolWindowInteractionContractTest {

    private static final Size VIEWPORT = new Size(100, 30);
    private static final Duration WAIT = Duration.ofSeconds(3);
    private static final KeyModifiers CTRL_ALT = KeyModifiers.of(true, true, false);
    private static final String HEADER = "Incoming calls of helper";
    private static final String MAIN_ROW = "+ main  Caller  Caller.java:3";
    private static final String TOP_ROW = "+ top  Top  Top.java:10";
    private static final String SCROLLED_ROW = "caller04";

    @TempDir
    Path project;

    @Test
    void keyboardAndPointerOpenTheSameCallSiteAndKeepTheWindowOnScreen() throws Exception {
        project = project.toRealPath();
        Path topFile = project.resolve("Top.java");

        String byKeyboard;
        try (Session session = open(callers(60))) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', CTRL_ALT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(HEADER), WAIT), fixture.renderedText());
            assertTrue(fixture.renderedText().contains("> " + MAIN_ROW), fixture.renderedText());
            fixture.press(KeyCode.ENTER);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(TOP_ROW), WAIT), fixture.renderedText());
            fixture.press(KeyCode.DOWN);
            fixture.press(' ');
            assertTrue(fixture.await(() -> opened(session, topFile), WAIT), fixture.renderedText());
            byKeyboard = session.editor().activeDocument().orElseThrow().file();
        }

        String byPointer;
        try (Session session = open(callers(60))) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', CTRL_ALT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(HEADER), WAIT), fixture.renderedText());
            Rect area = fixture.pilot().findElement("tool-call-hierarchy");
            int mainRow = rowContaining(fixture.renderedText(), "main  Caller");
            assertTrue(mainRow >= area.y() && mainRow < area.bottom(), fixture.renderedText());
            fixture.pilot().click(area.x() + 2, mainRow);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(TOP_ROW), WAIT), fixture.renderedText());
            int topRow = rowContaining(fixture.renderedText(), "top  Top");
            fixture.pilot().doubleClick(area.x() + 2, topRow);
            assertTrue(fixture.await(() -> opened(session, topFile), WAIT), fixture.renderedText());
            byPointer = session.editor().activeDocument().orElseThrow().file();
        }

        assertEquals(topFile.toAbsolutePath().toString(), byKeyboard);
        assertEquals(byKeyboard, byPointer, "a double click opens the same call site that Down and Space open");
    }

    @Test
    void aScrolledRowExpandsTheRowUnderThePointer() throws Exception {
        try (Session session = open(callers(60))) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', CTRL_ALT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(HEADER), WAIT), fixture.renderedText());
            Rect area = fixture.pilot().findElement("tool-call-hierarchy");
            fixture.scrollDown(area.x() + 2, area.y() + 2);
            fixture.scrollDown(area.x() + 2, area.y() + 2);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(SCROLLED_ROW), WAIT),
                    fixture.renderedText());
            assertFalse(fixture.renderedText().contains("caller00"), fixture.renderedText());
            fixture.pilot().click(area.x() + 2, area.y() + 1);
            assertTrue(fixture.await(() -> fixture.renderedText().contains("- " + SCROLLED_ROW), WAIT),
                    fixture.renderedText());
            assertFalse(fixture.renderedText().contains("caller00"), fixture.renderedText());
        }
    }

    @Test
    void anOutOfBoundsClickLeavesTheTreeAndTheEditorUnchanged() throws Exception {
        try (Session session = open(callers(3))) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', CTRL_ALT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(HEADER), WAIT), fixture.renderedText());
            Rect area = fixture.pilot().findElement("tool-call-hierarchy");
            String opened = session.editor().activeDocument().orElseThrow().file();
            fixture.pilot().click(area.x() + 2, area.y() - 1);
            fixture.pilot().doubleClick(area.x() + 2, area.y() - 1);
            assertFalse(fixture.renderedText().contains("+ top"), fixture.renderedText());
            assertTrue(fixture.renderedText().contains("> " + MAIN_ROW), fixture.renderedText());
            assertEquals(opened, session.editor().activeDocument().orElseThrow().file());
        }
    }

    @Test
    void aResizeKeepsTheRowsUnderTheLatestGeometry() throws Exception {
        try (Session session = open(callers(3))) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', CTRL_ALT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(HEADER), WAIT), fixture.renderedText());
            fixture.resize(80, 20);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(HEADER), WAIT), fixture.renderedText());
            Rect area = fixture.pilot().findElement("tool-call-hierarchy");
            int mainRow = rowContaining(fixture.renderedText(), "main  Caller");
            assertTrue(mainRow >= area.y() && mainRow < area.bottom(), fixture.renderedText());
            fixture.pilot().click(area.x() + 2, mainRow);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(TOP_ROW), WAIT), fixture.renderedText());
        }
    }

    private static LongSupplier steadyClock() {
        AtomicLong now = new AtomicLong();
        return () -> now.addAndGet(1_000_000L);
    }

    private static boolean opened(Session session, Path file) {
        return session.editor().activeDocument()
                .map(document -> document.file().equals(file.toAbsolutePath().toString()))
                .orElse(false);
    }

    private Session open(Callers provider) throws Exception {
        Files.writeString(project.resolve("Target.java"), "helper();\n");
        Files.writeString(project.resolve("Top.java"), "line\n".repeat(12));
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new EditorBridge.OpenRequest(project.resolve("Target.java"), 0));
        VintelliShell shell = new VintelliShell(ShellConfig.of(
                List.of(editor, new CallHierarchyToolWindow(() -> themes, steadyClock())), new ShellState(), themes)
                .withCapabilityRegistry(new TestRegistry(provider)));
        return new Session(editor, ToolWindowPilotFixture.open(shell, VIEWPORT));
    }

    /**
     * The callers of {@code helper}: {@code main} and {@code other}, then {@code extra} callers named {@code callerNN}
     * that make the list scroll. Each caller in turn has one caller, keyed by the file it lives in.
     */
    private Callers callers(int extra) {
        List<CallSite> roots = new ArrayList<>();
        roots.add(new CallSite("main", "Caller", new SourcePosition(project.resolve("Caller.java"), 2, 4)));
        roots.add(new CallSite("other", "Other", new SourcePosition(project.resolve("Other.java"), 5, 0)));
        for (int index = 0; index < extra; index++) {
            roots.add(new CallSite(String.format("caller%02d", index), "Pool",
                    new SourcePosition(project.resolve("Pool.java"), index, 0)));
        }
        List<CallSite> top = List.of(new CallSite("top", "Top", new SourcePosition(project.resolve("Top.java"), 9, 4)));
        return new Callers(Map.of("Target.java", roots, "Caller.java", top, "Pool.java", top));
    }

    private static int rowContaining(String screen, String text) {
        List<String> rows = screen.lines().toList();
        for (int row = 0; row < rows.size(); row++) {
            if (rows.get(row).contains(text)) {
                return row;
            }
        }
        throw new AssertionError("no row contains " + text + ":\n" + screen);
    }

    private record Session(BuiltinEditor editor, ToolWindowPilotFixture fixture) implements AutoCloseable {

        @Override
        public void close() throws Exception {
            fixture.close();
        }
    }

    private record Callers(Map<String, List<CallSite>> byFile) implements CallHierarchyCapability {

        @Override
        public CapabilityResult<List<CallSite>> callers(SourcePosition position) {
            return CapabilityResult.ok(byFile.getOrDefault(String.valueOf(position.filePath().getFileName()), List.of()));
        }

        @Override
        public CapabilityResult<List<CallSite>> callees(SourcePosition position) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public String identifier() {
            return "call-hierarchy-contract-test";
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }

        @Override
        public String provenance() {
            return "temporary call hierarchy provider";
        }
    }

    private record TestRegistry(CallHierarchyCapability provider) implements CapabilityRegistry {
        @Override public CapabilitySelection<RunCapability> run() { return unavailable(CapabilityType.RUN); }
        @Override public CapabilitySelection<TerminalCapability> terminal() { return unavailable(CapabilityType.TERMINAL); }
        @Override public CapabilitySelection<ReadFileCapability> readFile() { return unavailable(CapabilityType.READ_FILE); }
        @Override public CapabilitySelection<DiagnosticsCapability> diagnostics() { return unavailable(CapabilityType.DIAGNOSTICS); }
        @Override public CapabilitySelection<CallHierarchyCapability> callHierarchy() {
            return CapabilitySelection.selected(CapabilityType.CALL_HIERARCHY, provider);
        }
        @Override public CapabilitySelection<CodeActionCapability> codeActions() { return unavailable(CapabilityType.CODE_ACTION); }
        @Override public CapabilitySelection<EditorBridge> editorBridge() { return unavailable(CapabilityType.EDITOR_BRIDGE); }
        @Override public CapabilitySelection<VersionControlCapability> versionControl() { return unavailable(CapabilityType.VERSION_CONTROL); }
        @Override public List<CapabilityStatus> snapshot() { return List.of(); }

        private static <T> CapabilitySelection<T> unavailable(CapabilityType type) {
            return CapabilitySelection.unavailable(type, "not configured");
        }
    }
}
