package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityStatus;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.AttachRequest;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugCapabilities;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugFrame;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugRequest;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugScope;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSession;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSessionSnapshot;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugThread;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.capability.ProjectFileOperations;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.ReadFileCapability;
import dev.omatheusmesmo.vintelli.api.capability.RunCapability;
import dev.omatheusmesmo.vintelli.api.capability.TerminalCapability;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.tamboui.layout.Size;
import dev.tamboui.toolkit.app.ToolkitTestRunner;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.pilot.Pilot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The window that the status line names keeps the keyboard when a debug stop, a step or a frame selection
 * shows the execution line in the editor: keys meant for the Debug window never edit the source (issue 714).
 */
class DebugWindowFocusShellTest {

    private static final Size SIZE = new Size(120, 40);
    private static final Duration SETTLE = Duration.ofMillis(120);
    private static final String SOURCE = "one();\ntwo();\nthree();\nfour();\nfive();\nsix();\n";
    private static final String DEBUG_WINDOW = "tool-debug";

    @TempDir
    Path project;

    @Test
    void keysAfterRefreshStayInTheDebugWindow() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);

            fixture.refresh(pilot);
            fixture.press(pilot, KeyCode.DOWN);
            fixture.press(pilot, 'j');
            fixture.press(pilot, KeyCode.ENTER);
            fixture.awaitLine(pilot, 4);

            fixture.assertDebugWindowOwnsKeys(test, 4);
        }
    }

    @Test
    void selectingAFrameKeepsTheKeyboard() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);
            fixture.refresh(pilot);
            fixture.press(pilot, 'j');
            fixture.press(pilot, 'j');

            fixture.press(pilot, KeyCode.ENTER);
            fixture.awaitLine(pilot, 4);
            fixture.press(pilot, 'j');
            fixture.press(pilot, KeyCode.ENTER);

            fixture.assertDebugWindowOwnsKeys(test, 4);
        }
    }

    @Test
    void stepOverKeepsTheKeyboard() throws Exception {
        assertSteppingKeepsTheKeyboard(KeyCode.F8, KeyModifiers.NONE, "stepOver");
    }

    @Test
    void stepIntoKeepsTheKeyboard() throws Exception {
        assertSteppingKeepsTheKeyboard(KeyCode.F7, KeyModifiers.NONE, "stepInto");
    }

    @Test
    void stepOutKeepsTheKeyboard() throws Exception {
        assertSteppingKeepsTheKeyboard(KeyCode.F8, KeyModifiers.SHIFT, "stepOut");
    }

    @Test
    void aBreakpointHitAfterResumeShowsTheLineAndKeepsTheKeyboard() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);

            pilot.press(KeyCode.F9);
            fixture.await(pilot, () -> fixture.session.calls.contains("resume"));
            fixture.session.stopAt(3);
            fixture.awaitLine(pilot, 3);
            fixture.press(pilot, 'j');
            fixture.press(pilot, KeyCode.ENTER);

            fixture.assertDebugWindowOwnsKeys(test, 3);
        }
    }

    @Test
    void stoppingTheSessionLeavesTheKeyboardInTheDebugWindow() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);
            fixture.refresh(pilot);

            assertTrue(fixture.run.performAction(KeyActions.RUN_STOP));
            fixture.await(pilot, () -> fixture.run.activeDebugSession() == null);
            fixture.press(pilot, KeyCode.DOWN);
            fixture.press(pilot, 'j');
            fixture.press(pilot, 'x');
            fixture.press(pilot, KeyCode.ENTER);

            fixture.assertSourceUntouched(0);
            assertEquals(DEBUG_WINDOW, test.runner().focusManager().focusedId());
        }
    }

    @Test
    void aSessionThatEndsByItselfLeavesTheKeyboardInTheDebugWindow() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);
            fixture.refresh(pilot);

            fixture.session.terminate();
            pilot.pause(Duration.ofMillis(400));
            fixture.uiWork.drain();
            fixture.press(pilot, 'j');
            fixture.press(pilot, 'x');
            fixture.press(pilot, KeyCode.ENTER);

            fixture.assertDebugWindowOwnsKeys(test, 0);
        }
    }

    @Test
    void restartingFromTheDebugWindowKeepsTheKeyboard() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);
            assertTrue(fixture.run.performAction(KeyActions.RUN_STOP));
            fixture.await(pilot, () -> fixture.run.activeDebugSession() == null && !fixture.run.debugging());

            fixture.session.stopAt(2);
            pilot.press(KeyCode.F9, KeyModifiers.SHIFT);
            fixture.await(pilot, () -> fixture.run.activeDebugSession() != null);
            fixture.awaitLine(pilot, 2);
            fixture.press(pilot, 'j');
            fixture.press(pilot, KeyCode.ENTER);

            fixture.assertSourceUntouched(2);
            assertEquals(DEBUG_WINDOW, test.runner().focusManager().focusedId());
        }
    }

    @Test
    void smartStepIntoHandsTheKeyboardToTheEditorAndSaysSo() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);

            pilot.press(KeyCode.F7, KeyModifiers.SHIFT);
            fixture.await(pilot, fixture.run::smartStepOpen);
            pilot.pause(SETTLE);
            fixture.press(pilot, KeyCode.ESCAPE);

            assertEquals(BuiltinEditor.TEXT_AREA_ID, test.runner().focusManager().focusedId());
            assertFalse(fixture.shell.toolWindowFocused("debug"));
        }
    }

    @Test
    void aStopWhileTheEditorHasTheKeyboardLeavesItThere() throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            pilot.pause(SETTLE);
            test.runner().focusManager().setFocus(BuiltinEditor.TEXT_AREA_ID);
            pilot.pause(SETTLE);

            fixture.session.stopAt(3);
            fixture.awaitLine(pilot, 3);
            fixture.press(pilot, 'x');

            assertTrue(fixture.editor.activeDocument().orElseThrow().text().contains("xfour();"));
        }
    }

    private void assertSteppingKeepsTheKeyboard(KeyCode key, KeyModifiers modifiers, String call) throws Exception {
        Fixture fixture = new Fixture(project);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            fixture.focusDebugWindow(test, pilot);

            pilot.press(key, modifiers);
            fixture.await(pilot, () -> fixture.session.calls.contains(call));
            fixture.awaitLine(pilot, 1);
            fixture.press(pilot, KeyCode.DOWN);
            fixture.press(pilot, 'j');
            fixture.press(pilot, KeyCode.ENTER);

            fixture.assertDebugWindowOwnsKeys(test, 1);
        }
    }

    private static final class Fixture {
        private final UiWorkQueue uiWork = new UiWorkQueue();
        private final SteppingSession session;
        private final RunToolWindow run;
        private final DebugToolWindow debug;
        private final BuiltinEditor editor;
        private final VintelliShell shell;

        private Fixture(Path project) throws Exception {
            Path file = project.toRealPath().resolve("Main.java");
            Files.writeString(file, SOURCE);
            session = new SteppingSession(file);
            FakeDebugProvider debugProvider = new FakeDebugProvider(session);
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project.toRealPath(), null, themes::editorPalette);
            FakeRegistry registry = new FakeRegistry(new FakeRunProvider(), debugProvider, editor);
            run = new RunToolWindow(() -> themes, registry, uiWork, ".");
            run.refreshConfigurations();
            drainUntil(() -> run.configurations().size() == 1);
            debug = new DebugToolWindow(() -> themes, run, uiWork, editor);
            shell = new VintelliShell(ShellConfig.of(new ToolWindowRegistry(List.of(run, debug, editor)).toolWindows(),
                    new ShellState(), themes).withFileOperations(new NoopFileOperations()));
            assertTrue(run.performAction(KeyActions.RUN_DEBUG));
            drainUntil(() -> run.debugging() && run.activeDebugSession() != null && editor.currentFile().isPresent());
        }

        ToolkitTestRunner runShell() throws Exception {
            ToolkitTestRunner test = ToolkitTestRunner.runTest(shell::root, SIZE);
            test.runner().styleEngine(shell.themes().engine());
            test.runner().eventRouter().addGlobalHandler(shell);
            shell.bindQuit(test.runner()::quit);
            return test;
        }

        void focusDebugWindow(ToolkitTestRunner test, Pilot pilot) throws Exception {
            await(pilot, () -> test.runner().focusManager().focusedId() != null);
            pilot.press('3', KeyModifiers.ALT);
            await(pilot, () -> "Tool window: Debug".equals(shell.status()));
            assertEquals(DEBUG_WINDOW, test.runner().focusManager().focusedId());
        }

        void refresh(Pilot pilot) throws Exception {
            pilot.press('r');
            await(pilot, () -> "Scopes loaded".equals(debug.statusMessage()));
            pilot.pause(SETTLE);
        }

        void press(Pilot pilot, KeyCode key) throws Exception {
            pilot.press(key);
            pilot.pause(SETTLE);
            uiWork.drain();
        }

        void press(Pilot pilot, char key) throws Exception {
            pilot.press(key);
            pilot.pause(SETTLE);
            uiWork.drain();
        }

        void await(Pilot pilot, BooleanSupplier condition) throws Exception {
            drainUntil(condition);
            pilot.pause(SETTLE);
        }

        void awaitLine(Pilot pilot, int line) throws Exception {
            await(pilot, () -> editor.activeDocument().orElseThrow().line() == line);
        }

        void assertDebugWindowOwnsKeys(ToolkitTestRunner test, int line) throws Exception {
            assertSourceUntouched(line);
            assertEquals(DEBUG_WINDOW, test.runner().focusManager().focusedId());
            assertTrue(shell.toolWindowFocused("debug"));
        }

        void assertSourceUntouched(int line) throws IOException {
            BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
            assertEquals(SOURCE, document.text());
            assertFalse(document.dirty());
            assertEquals(line, document.line());
        }

        private void drainUntil(BooleanSupplier condition) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
                uiWork.drain();
                Thread.sleep(10);
            }
            uiWork.drain();
            assertTrue(condition.getAsBoolean());
        }
    }

    private static final class SteppingSession implements DebugSession {
        private final List<String> calls = new CopyOnWriteArrayList<>();
        private final Path file;
        private volatile DebugCapability.State state = DebugCapability.State.STOPPED;
        private volatile int line = 1;
        private volatile DebugFrame selected;
        private volatile long generation = 1;

        private SteppingSession(Path file) {
            this.file = file;
        }

        synchronized void stopAt(int row) {
            line = row + 1;
            selected = null;
            state = DebugCapability.State.STOPPED;
            generation++;
        }

        synchronized void terminate() {
            state = DebugCapability.State.TERMINATED;
            generation++;
        }

        private DebugFrame top() {
            return new DebugFrame("main", file.toString(), line, 1, 11);
        }

        @Override public synchronized DebugSessionSnapshot snapshot() {
            DebugFrame current = selected == null ? top() : selected;
            return new DebugSessionSnapshot("fake", "First launch", state, List.of(new DebugThread(1, "main")), "",
                    "breakpoint", 1, state == DebugCapability.State.STOPPED ? current : null,
                    new DebugCapabilities(true, true, true, true, true, true, true));
        }

        @Override public long inspectionGeneration() { return generation; }
        @Override public CapabilityResult<List<DebugThread>> threads() {
            return CapabilityResult.ok(List.of(new DebugThread(1, "main")));
        }
        @Override public CapabilityResult<List<DebugFrame>> stackTrace(int threadId) {
            return CapabilityResult.ok(List.of(top(), new DebugFrame("caller", file.toString(), 5, 1, 12)));
        }
        @Override public CapabilityResult<List<DebugScope>> scopes(int frameId) {
            return CapabilityResult.ok(List.of(new DebugScope("Locals", 7, false)));
        }
        @Override public synchronized CapabilityResult<Boolean> selectFrame(DebugFrame frame) {
            selected = frame;
            return CapabilityResult.ok(true);
        }
        @Override public synchronized CapabilityResult<Boolean> resume() {
            calls.add("resume");
            state = DebugCapability.State.RUNNING;
            generation++;
            return CapabilityResult.ok(true);
        }
        @Override public CapabilityResult<Boolean> stepOver() { return step("stepOver"); }
        @Override public CapabilityResult<Boolean> stepInto() { return step("stepInto"); }
        @Override public CapabilityResult<Boolean> stepOut() { return step("stepOut"); }
        @Override public CapabilityResult<List<DebugCapability.StepInTarget>> stepInTargets(int frameId) {
            return CapabilityResult.ok(List.of(new DebugCapability.StepInTarget(8, "one()", 1, 1, 1, 4),
                    new DebugCapability.StepInTarget(9, "two()", 1, 1, 1, 4)));
        }
        private CapabilityResult<Boolean> step(String call) {
            stopAt(line);
            calls.add(call);
            return CapabilityResult.ok(true);
        }
        @Override public CapabilityResult<Boolean> disconnect() { return CapabilityResult.ok(true); }
        @Override public void cancel() { }
    }

    private static final class NoopFileOperations implements ProjectFileOperations {
        @Override public CapabilityResult<Path> createFile(Path directory, String name) {
            return CapabilityResult.ok(directory.resolve(name));
        }
        @Override public CapabilityResult<Path> createDirectory(Path directory, String name) {
            return CapabilityResult.ok(directory.resolve(name));
        }
        @Override public CapabilityResult<Path> rename(Path entry, String name) { return CapabilityResult.ok(entry); }
        @Override public CapabilityResult<Path> delete(Path entry) { return CapabilityResult.ok(entry); }
    }

    private record FakeDebugProvider(DebugSession session) implements DebugCapability {
        @Override public String identifier() { return "fake-dap"; }
        @Override public ProviderHealth health() { return ProviderHealth.available(); }
        @Override public String provenance() { return "fake DAP"; }
        @Override public CapabilityResult<DebugSession> launch(DebugRequest request, Consumer<String> outputLines) {
            return CapabilityResult.failed(new CapabilityFailure("Not used", ""));
        }
        @Override public CapabilityResult<DebugSession> attach(AttachRequest request, Consumer<String> outputLines) {
            return CapabilityResult.ok(session);
        }
        @Override public List<DebugSessionSnapshot> snapshot() { return List.of(); }
    }

    private static final class FakeRunProvider implements RunCapability {
        @Override public String identifier() { return "idea"; }
        @Override public ProviderHealth health() { return ProviderHealth.available(); }
        @Override public String provenance() { return "IDEA MCP"; }
        @Override public DebugSupport debugSupport(String configurationName) { return new DebugSupport(true, ""); }

        @Override
        public CapabilityResult<RunHandle> startDebug(RunRequest request, int port, Consumer<String> output,
                Consumer<RunCompletion> completion) {
            return start(request, output, completion);
        }

        @Override
        public CapabilityResult<List<RunConfiguration>> listConfigurations() {
            return CapabilityResult.ok(List.of(new RunConfiguration("idea:First", "First launch")));
        }

        @Override
        public CapabilityResult<RunHandle> start(RunRequest request, Consumer<String> output) {
            return start(request, output, ignored -> { });
        }

        @Override
        public CapabilityResult<RunHandle> start(RunRequest request, Consumer<String> output,
                Consumer<RunCompletion> completion) {
            return CapabilityResult.ok(new RunHandle() {
                @Override public void cancel() {
                    completion.accept(new RunCompletion(RunOutcome.CANCELLED, Optional.empty()));
                }
                @Override public boolean supportsCancellation() { return true; }
            });
        }
    }

    private record FakeRegistry(RunCapability runner, DebugCapability debugger, EditorBridge bridge)
            implements CapabilityRegistry {
        @Override public CapabilitySelection<RunCapability> run() {
            return CapabilitySelection.selected(CapabilityType.RUN, runner);
        }
        @Override public CapabilitySelection<DebugCapability> debug() {
            return CapabilitySelection.selected(CapabilityType.DEBUG, debugger);
        }
        @Override public CapabilitySelection<EditorBridge> editorBridge() {
            return CapabilitySelection.selected(CapabilityType.EDITOR_BRIDGE, bridge);
        }
        @Override public CapabilitySelection<TerminalCapability> terminal() { return unavailable(CapabilityType.TERMINAL); }
        @Override public CapabilitySelection<ReadFileCapability> readFile() { return unavailable(CapabilityType.READ_FILE); }
        @Override public CapabilitySelection<DiagnosticsCapability> diagnostics() { return unavailable(CapabilityType.DIAGNOSTICS); }
        @Override public CapabilitySelection<CallHierarchyCapability> callHierarchy() { return unavailable(CapabilityType.CALL_HIERARCHY); }
        @Override public CapabilitySelection<CodeActionCapability> codeActions() { return unavailable(CapabilityType.CODE_ACTION); }
        @Override public CapabilitySelection<VersionControlCapability> versionControl() { return unavailable(CapabilityType.VERSION_CONTROL); }
        @Override public List<CapabilityStatus> snapshot() {
            return List.of(CapabilityStatus.available(CapabilityType.RUN, runner.identifier(), runner.provenance(),
                    List.of()));
        }

        private static <T> CapabilitySelection<T> unavailable(CapabilityType type) {
            return CapabilitySelection.unavailable(type, "not configured");
        }
    }
}
