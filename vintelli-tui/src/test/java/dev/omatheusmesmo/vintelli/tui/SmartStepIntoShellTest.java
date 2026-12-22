package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityStatus;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugCapabilities;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugFrame;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSession;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSessionSnapshot;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugThread;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.StepInTarget;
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
 * Smart Step Into through the real shell: Shift+F7 reads the calls of the stopped line, the keys choose one
 * and Enter steps into it.
 */
class SmartStepIntoShellTest {

    private static final Size SIZE = new Size(120, 30);
    private static final Duration SETTLE = Duration.ofMillis(150);
    private static final List<StepInTarget> THREE_CALLS = List.of(new StepInTarget(7, "trim()", 1, 34, 1, 40),
            new StepInTarget(8, "save(..)", 1, 9, 1, 42), new StepInTarget(9, "toEntity(..)", 1, 21, 1, 41));

    @TempDir
    Path project;

    @Test
    void enterStepsIntoTheSecondCallFromTheLeft() throws Exception {
        Fixture fixture = Fixture.attached(project, true, THREE_CALLS);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            pilot.pause(SETTLE);

            fixture.openChoice(pilot);
            fixture.awaitStatus(status -> status.startsWith("Smart Step Into: save(..) (1 of 3)"));

            fixture.press(pilot, KeyCode.RIGHT, KeyModifiers.NONE);
            fixture.awaitStatus(status -> status.startsWith("Smart Step Into: toEntity(..) (2 of 3)"));
            fixture.press(pilot, KeyCode.TAB, KeyModifiers.NONE);
            fixture.awaitStatus(status -> status.contains("(3 of 3)"));
            fixture.press(pilot, KeyCode.LEFT, KeyModifiers.NONE);
            assertEquals(List.of(), fixture.session.calls);

            pilot.press(KeyCode.ENTER);
            pilot.pause(SETTLE);
            fixture.awaitCalls(1);

            assertEquals(List.of("stepInto:9"), fixture.session.calls);
            assertFalse(fixture.run.smartStepOpen());
        }
    }

    @Test
    void escapeCancelsWithoutStepping() throws Exception {
        Fixture fixture = Fixture.attached(project, true, THREE_CALLS);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            pilot.pause(SETTLE);
            fixture.openChoice(pilot);

            fixture.press(pilot, KeyCode.ESCAPE, KeyModifiers.NONE);

            fixture.awaitStatus("Smart Step Into cancelled"::equals);
            assertFalse(fixture.run.smartStepOpen());
            assertEquals(List.of(), fixture.session.calls);
        }
    }

    @Test
    void aSingleCallIsSteppedIntoAtOnce() throws Exception {
        Fixture fixture = Fixture.attached(project, true, List.of(THREE_CALLS.get(1)));
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            pilot.pause(SETTLE);

            pilot.press(KeyCode.F7, KeyModifiers.SHIFT);
            pilot.pause(SETTLE);
            fixture.awaitCalls(1);

            assertEquals(List.of("stepInto:8"), fixture.session.calls);
            assertFalse(fixture.run.smartStepOpen());
        }
    }

    @Test
    void aLineWithoutTargetsFallsBackToStepIntoAndSaysSo() throws Exception {
        Fixture fixture = Fixture.attached(project, true, List.of());
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            pilot.pause(SETTLE);

            pilot.press(KeyCode.F7, KeyModifiers.SHIFT);
            pilot.pause(SETTLE);
            awaitUi(fixture.uiWork, () -> fixture.run.statusMessage().startsWith("No step into targets"));
            pilot.pause(SETTLE);

            assertEquals(List.of("stepInto"), fixture.session.calls);
            fixture.awaitStatus("No step into targets: stepped into the next call"::equals);
        }
    }

    @Test
    void anAdapterWithoutStepInTargetsSaysSoAndRequestsNothing() throws Exception {
        Fixture fixture = Fixture.attached(project, false, THREE_CALLS);
        try (ToolkitTestRunner test = fixture.runShell()) {
            Pilot pilot = test.pilot();
            pilot.pause(SETTLE);

            pilot.press(KeyCode.F7, KeyModifiers.SHIFT);
            pilot.pause(SETTLE);

            fixture.awaitStatus("Smart Step Into unavailable: the debug adapter does not support step into targets"::equals);
            assertEquals(0, fixture.session.targetRequests);
            assertEquals(List.of(), fixture.session.calls);
        }
    }

    private static void awaitUi(UiWorkQueue queue, BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            queue.drain();
            Thread.sleep(10);
        }
        queue.drain();
        assertTrue(condition.getAsBoolean());
    }

    private static final class Fixture {
        private final UiWorkQueue uiWork = new UiWorkQueue();
        private final FakeRunProvider runProvider = new FakeRunProvider();
        private final FakeDebugProvider debugProvider = new FakeDebugProvider();
        private final RecordingSession session;
        private final RunToolWindow run;
        private final BuiltinEditor editor;
        private final VintelliShell shell;

        private Fixture(Path project, boolean supported, List<StepInTarget> targets) throws Exception {
            Path file = project.toRealPath().resolve("Main.java");
            Files.writeString(file, "service.save(mapper.toEntity(dto.trim()));\n");
            session = new RecordingSession(file, supported, targets);
            debugProvider.session = session;
            ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
            editor = new BuiltinEditor(project.toRealPath(), null, themes::editorPalette);
            FakeRegistry registry = new FakeRegistry(runProvider, debugProvider, editor);
            run = new RunToolWindow(() -> themes, registry, uiWork, ".");
            run.refreshConfigurations();
            assertTrue(runProvider.listed.await(5, TimeUnit.SECONDS));
            awaitUi(uiWork, () -> run.configurations().size() == 1);
            shell = new VintelliShell(ShellConfig.of(new ToolWindowRegistry(List.of(run, editor)).toolWindows(),
                    new ShellState(), themes).withFileOperations(new NoopFileOperations()));
        }

        static Fixture attached(Path project, boolean supported, List<StepInTarget> targets) throws Exception {
            Fixture fixture = new Fixture(project, supported, targets);
            assertTrue(fixture.run.performAction(KeyActions.RUN_DEBUG));
            assertTrue(fixture.runProvider.started.await(5, TimeUnit.SECONDS));
            awaitUi(fixture.uiWork, () -> fixture.run.debugging() && fixture.run.activeDebugSession() != null
                    && fixture.editor.currentFile().isPresent());
            return fixture;
        }

        ToolkitTestRunner runShell() throws Exception {
            ToolkitTestRunner test = ToolkitTestRunner.runTest(shell::root, SIZE);
            test.runner().styleEngine(shell.themes().engine());
            test.runner().eventRouter().addGlobalHandler(shell);
            shell.bindQuit(test.runner()::quit);
            return test;
        }

        void openChoice(Pilot pilot) throws Exception {
            pilot.press(KeyCode.F7, KeyModifiers.SHIFT);
            pilot.pause(SETTLE);
            awaitUi(uiWork, run::smartStepOpen);
            pilot.pause(SETTLE);
        }

        void press(Pilot pilot, KeyCode key, KeyModifiers modifiers) throws Exception {
            pilot.press(key, modifiers);
            pilot.pause(SETTLE);
        }

        void awaitStatus(Predicate<String> expected) throws Exception {
            awaitUi(uiWork, () -> expected.test(shell.status()));
        }

        void awaitCalls(int count) throws Exception {
            awaitUi(uiWork, () -> session.calls.size() == count && run.statusMessage().endsWith("requested"));
        }
    }

    private static final class RecordingSession implements DebugSession {
        private final List<String> calls = new CopyOnWriteArrayList<>();
        private final Path file;
        private final boolean supported;
        private final List<StepInTarget> targets;
        private volatile int targetRequests;

        private RecordingSession(Path file, boolean supported, List<StepInTarget> targets) {
            this.file = file;
            this.supported = supported;
            this.targets = targets;
        }

        @Override public DebugSessionSnapshot snapshot() {
            return new DebugSessionSnapshot("fake", "First launch", DebugCapability.State.STOPPED,
                    List.of(new DebugThread(1, "main")), "", "breakpoint", 1, frame(),
                    new DebugCapabilities(true, true, true, true, true, true, supported));
        }

        private DebugFrame frame() {
            return new DebugFrame("main", file.toString(), 1, 1, 11);
        }

        @Override public CapabilityResult<List<DebugThread>> threads() {
            return CapabilityResult.ok(List.of(new DebugThread(1, "main")));
        }
        @Override public CapabilityResult<List<DebugFrame>> stackTrace(int threadId) {
            return CapabilityResult.ok(List.of(frame()));
        }
        @Override public CapabilityResult<List<StepInTarget>> stepInTargets(int frameId) {
            targetRequests++;
            return CapabilityResult.ok(targets);
        }
        @Override public CapabilityResult<Boolean> stepInto() {
            calls.add("stepInto");
            return CapabilityResult.ok(true);
        }
        @Override public CapabilityResult<Boolean> stepInto(int targetId) {
            calls.add("stepInto:" + targetId);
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

    private static final class FakeDebugProvider implements DebugCapability {
        private final CountDownLatch attached = new CountDownLatch(1);
        private volatile DebugSession session;

        @Override public String identifier() { return "fake-dap"; }
        @Override public ProviderHealth health() { return ProviderHealth.available(); }
        @Override public String provenance() { return "fake DAP"; }
        @Override public CapabilityResult<DebugSession> launch(DebugRequest request, Consumer<String> outputLines) {
            return CapabilityResult.failed(new CapabilityFailure("Not used", ""));
        }
        @Override public CapabilityResult<DebugSession> attach(AttachRequest request, Consumer<String> outputLines) {
            attached.countDown();
            return CapabilityResult.ok(session);
        }
        @Override public List<DebugSessionSnapshot> snapshot() { return List.of(); }
    }

    private static final class FakeRunProvider implements RunCapability {
        private final CountDownLatch listed = new CountDownLatch(1);
        private final CountDownLatch started = new CountDownLatch(1);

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
            listed.countDown();
            return CapabilityResult.ok(List.of(new RunConfiguration("idea:First", "First launch")));
        }

        @Override
        public CapabilityResult<RunHandle> start(RunRequest request, Consumer<String> output) {
            return start(request, output, ignored -> { });
        }

        @Override
        public CapabilityResult<RunHandle> start(RunRequest request, Consumer<String> output,
                Consumer<RunCompletion> completion) {
            started.countDown();
            return CapabilityResult.ok(() -> completion.accept(
                    new RunCompletion(RunOutcome.CANCELLED, Optional.empty())));
        }
    }

    private static final class FakeRegistry implements CapabilityRegistry {
        private final RunCapability run;
        private final DebugCapability debug;

        private final EditorBridge editor;

        private FakeRegistry(RunCapability run, DebugCapability debug, EditorBridge editor) {
            this.run = run;
            this.debug = debug;
            this.editor = editor;
        }

        @Override public CapabilitySelection<RunCapability> run() {
            return CapabilitySelection.selected(CapabilityType.RUN, run);
        }
        @Override public CapabilitySelection<DebugCapability> debug() {
            return CapabilitySelection.selected(CapabilityType.DEBUG, debug);
        }
        @Override public CapabilitySelection<EditorBridge> editorBridge() {
            return CapabilitySelection.selected(CapabilityType.EDITOR_BRIDGE, editor);
        }
        @Override public CapabilitySelection<TerminalCapability> terminal() { return unavailable(CapabilityType.TERMINAL); }
        @Override public CapabilitySelection<ReadFileCapability> readFile() { return unavailable(CapabilityType.READ_FILE); }
        @Override public CapabilitySelection<DiagnosticsCapability> diagnostics() { return unavailable(CapabilityType.DIAGNOSTICS); }
        @Override public CapabilitySelection<CallHierarchyCapability> callHierarchy() { return unavailable(CapabilityType.CALL_HIERARCHY); }
        @Override public CapabilitySelection<CodeActionCapability> codeActions() { return unavailable(CapabilityType.CODE_ACTION); }
        @Override public CapabilitySelection<VersionControlCapability> versionControl() { return unavailable(CapabilityType.VERSION_CONTROL); }
        @Override public List<CapabilityStatus> snapshot() {
            return List.of(CapabilityStatus.available(CapabilityType.RUN, run.identifier(), run.provenance(),
                    List.of()));
        }

        private static <T> CapabilitySelection<T> unavailable(CapabilityType type) {
            return CapabilitySelection.unavailable(type, "not configured");
        }
    }
}
