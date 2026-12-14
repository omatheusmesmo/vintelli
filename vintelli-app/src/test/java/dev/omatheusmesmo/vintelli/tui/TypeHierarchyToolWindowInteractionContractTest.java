package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityStatus;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.ReadFileCapability;
import dev.omatheusmesmo.vintelli.api.capability.RunCapability;
import dev.omatheusmesmo.vintelli.api.capability.TerminalCapability;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.TypeSite;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TypeHierarchyToolWindowInteractionContractTest {

    private static final Size VIEWPORT = new Size(100, 30);
    private static final Duration WAIT = Duration.ofSeconds(3);
    private static final String SUPERTYPES_HEADER = "Supertypes of Target  (s: Subtypes)";
    private static final String SUBTYPES_HEADER = "Subtypes of Target  (s: Supertypes)";
    private static final String BASE_ROW = "> + Base  shapes  Base.java:4";
    private static final String EXPANDED_BASE_ROW = "> - Base  shapes  Base.java:4";
    private static final String IMPL_ROW = "> + Impl  impls  Impl.java:6";
    private static final String ROOT_ROW = "+ Root  core  Root.java:2";

    @TempDir
    Path project;

    @Test
    void supertypesAndSubtypesOfTheCaretTypeAreListedAndToggledWithS() throws Exception {
        project = project.toRealPath();
        try (Session session = open(types())) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(SUPERTYPES_HEADER), WAIT),
                    fixture.renderedText());
            assertTrue(fixture.renderedText().contains(BASE_ROW), fixture.renderedText());

            fixture.press('s');
            assertTrue(fixture.await(() -> fixture.renderedText().contains(SUBTYPES_HEADER), WAIT),
                    fixture.renderedText());
            assertTrue(fixture.renderedText().contains(IMPL_ROW), fixture.renderedText());
            assertFalse(fixture.renderedText().contains("Base  shapes"), fixture.renderedText());
        }
    }

    @Test
    void enterAndADoubleClickOpenTheSameType() throws Exception {
        project = project.toRealPath();
        Path base = project.resolve("Base.java");

        String byKeyboard;
        try (Session session = open(types())) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(BASE_ROW), WAIT), fixture.renderedText());
            fixture.press(KeyCode.ENTER);
            assertTrue(fixture.await(() -> opened(session, base), WAIT), fixture.renderedText());
            byKeyboard = session.editor().activeDocument().orElseThrow().file();
        }

        String byPointer;
        try (Session session = open(types())) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(BASE_ROW), WAIT), fixture.renderedText());
            Rect area = fixture.pilot().findElement("tool-type-hierarchy");
            int baseRow = rowContaining(fixture.renderedText(), "Base  shapes");
            assertTrue(baseRow >= area.y() && baseRow < area.bottom(), fixture.renderedText());
            fixture.pilot().doubleClick(area.x() + 6, baseRow);
            assertTrue(fixture.await(() -> opened(session, base), WAIT), fixture.renderedText());
            byPointer = session.editor().activeDocument().orElseThrow().file();
        }

        assertEquals(base.toAbsolutePath().toString(), byKeyboard);
        assertEquals(byKeyboard, byPointer, "a double click opens the same type that Enter opens");
    }

    @Test
    void rightExpandsATypeOnDemandAndLeftCollapsesIt() throws Exception {
        project = project.toRealPath();
        try (Session session = open(types())) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(BASE_ROW), WAIT), fixture.renderedText());
            assertFalse(fixture.renderedText().contains(ROOT_ROW), fixture.renderedText());

            fixture.press(KeyCode.RIGHT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(EXPANDED_BASE_ROW)
                    && fixture.renderedText().contains(ROOT_ROW), WAIT), fixture.renderedText());

            fixture.press(KeyCode.LEFT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(BASE_ROW)
                    && !fixture.renderedText().contains(ROOT_ROW), WAIT), fixture.renderedText());
        }
    }

    @Test
    void anUnavailableProviderSaysSoInTheHeader() throws Exception {
        project = project.toRealPath();
        try (Session session = open(null)) {
            ToolWindowPilotFixture fixture = session.fixture();
            fixture.press('h', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> fixture.renderedText()
                    .contains("Type hierarchy unavailable: not configured"), WAIT), fixture.renderedText());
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

    private Session open(TypeHierarchyCapability provider) throws Exception {
        Files.writeString(project.resolve("Target.java"), "Target extends Base\n");
        Files.writeString(project.resolve("Base.java"), "class Base extends Root\n".repeat(4));
        Files.writeString(project.resolve("Root.java"), "class Root\n".repeat(3));
        Files.writeString(project.resolve("Impl.java"), "class Impl extends Target\n".repeat(7));
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new EditorBridge.OpenRequest(project.resolve("Target.java"), 0));
        VintelliShell shell = new VintelliShell(ShellConfig.of(
                List.of(editor, new TypeHierarchyToolWindow(() -> themes, steadyClock())), new ShellState(), themes)
                .withCapabilityRegistry(new TestRegistry(provider)));
        return new Session(editor, ToolWindowPilotFixture.open(shell, VIEWPORT));
    }

    /**
     * The supertypes and subtypes of {@code Target}: {@code Base} extends {@code Root}, and {@code Impl} extends
     * {@code Target}. Each type names its enclosing package, and the positions point at the declaring files.
     */
    private Types types() {
        Map<String, List<TypeSite>> supertypes = Map.of(
                "Target.java", List.of(new TypeSite("Base", "shapes",
                        new SourcePosition(project.resolve("Base.java"), 3, 0))),
                "Base.java", List.of(new TypeSite("Root", "core",
                        new SourcePosition(project.resolve("Root.java"), 1, 0))));
        Map<String, List<TypeSite>> subtypes = Map.of(
                "Target.java", List.of(new TypeSite("Impl", "impls",
                        new SourcePosition(project.resolve("Impl.java"), 5, 0))));
        return new Types(supertypes, subtypes);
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

    private record Types(Map<String, List<TypeSite>> supertypesByFile, Map<String, List<TypeSite>> subtypesByFile)
            implements TypeHierarchyCapability {

        @Override
        public CapabilityResult<List<TypeSite>> supertypes(SourcePosition position) {
            return CapabilityResult.ok(supertypesByFile.getOrDefault(fileName(position), List.of()));
        }

        @Override
        public CapabilityResult<List<TypeSite>> subtypes(SourcePosition position) {
            return CapabilityResult.ok(subtypesByFile.getOrDefault(fileName(position), List.of()));
        }

        @Override
        public String identifier() {
            return "type-hierarchy-contract-test";
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }

        @Override
        public String provenance() {
            return "temporary type hierarchy provider";
        }

        private static String fileName(SourcePosition position) {
            return String.valueOf(position.filePath().getFileName());
        }
    }

    private record TestRegistry(TypeHierarchyCapability provider) implements CapabilityRegistry {
        @Override public CapabilitySelection<RunCapability> run() { return unavailable(CapabilityType.RUN); }
        @Override public CapabilitySelection<TerminalCapability> terminal() { return unavailable(CapabilityType.TERMINAL); }
        @Override public CapabilitySelection<ReadFileCapability> readFile() { return unavailable(CapabilityType.READ_FILE); }
        @Override public CapabilitySelection<DiagnosticsCapability> diagnostics() { return unavailable(CapabilityType.DIAGNOSTICS); }
        @Override public CapabilitySelection<CallHierarchyCapability> callHierarchy() { return unavailable(CapabilityType.CALL_HIERARCHY); }
        @Override public CapabilitySelection<CodeActionCapability> codeActions() { return unavailable(CapabilityType.CODE_ACTION); }
        @Override public CapabilitySelection<EditorBridge> editorBridge() { return unavailable(CapabilityType.EDITOR_BRIDGE); }
        @Override public CapabilitySelection<VersionControlCapability> versionControl() { return unavailable(CapabilityType.VERSION_CONTROL); }
        @Override public List<CapabilityStatus> snapshot() { return List.of(); }

        @Override
        public CapabilitySelection<TypeHierarchyCapability> typeHierarchy() {
            return provider == null
                    ? CapabilitySelection.unavailable(CapabilityType.TYPE_HIERARCHY, "not configured")
                    : CapabilitySelection.selected(CapabilityType.TYPE_HIERARCHY, provider);
        }

        private static <T> CapabilitySelection<T> unavailable(CapabilityType type) {
            return CapabilitySelection.unavailable(type, "not configured");
        }
    }
}
