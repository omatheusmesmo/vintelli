package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Severity;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.Location;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.editor.BreakpointsModel;
import dev.omatheusmesmo.vintelli.tui.editor.Bookmark;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.editor.DebugProviderFixture;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.icons.FileIconsFixture;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.omatheusmesmo.vintelli.tui.navigation.NavigationTarget;
import dev.omatheusmesmo.vintelli.tui.navigation.UsageSearch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorControllerTest {

    @TempDir
    Path tempDir;

    private Path project;
    private BuiltinEditor editor;
    private FileIcons icons;
    private EditorController controller;
    private final List<String> statuses = new ArrayList<>();
    private final List<String> focusTargets = new ArrayList<>();
    private int vcsRefreshes;
    private int diagnosticsRefreshes;
    private final Map<Path, String> readable = new HashMap<>();
    private FakeNavigation navigation;
    private boolean findWindowShown;
    private final List<UsageSearch> usageSearches = new ArrayList<>();
    private final BlockingQueue<Runnable> renderThreadWork = new LinkedBlockingQueue<>();

    @BeforeEach
    void setUp() throws IOException {
        project = Files.createDirectories(tempDir.resolve("project")).toRealPath();
        Files.createDirectories(project.resolve("src"));
        Files.writeString(project.resolve("src/Main.java"), "class Main {}\n");
        Files.writeString(project.resolve("src/Util.java"), "class Util {}\n");
        Files.writeString(tempDir.resolve("outside.txt"), "outside\n");
        editor = new BuiltinEditor(project, null, () -> null);
        ProjectTreeController projects = new ProjectTreeController(project, new ShellState(), null, null,
                statuses::add, () -> { }, () -> { });
        icons = FileIconsFixture.resolved(IconMode.ASCII, tempDir);
        controller = new EditorController(project, editor, projects, host(), icons);
    }

    @Test
    void rollingBackTheChangeAtTheCaretRestoresTheHeadTextAndUndoBringsItBack() {
        Path main = project.resolve("src/Main.java");
        controller.openFile(main, 0);
        editor.vcsStatus(Map.of(), Map.of("src/Main.java", Optional.of("class Original {}\n")));

        assertTrue(controller.handle(KeyActions.VCS_ROLLBACK_CHANGE, () -> { }));
        assertEquals("class Original {}\n", editor.openText(main).orElseThrow());

        assertTrue(editor.undo());
        assertEquals("class Main {}\n", editor.openText(main).orElseThrow());
    }

    @Test
    void theChangeNavigationActionsReportTheChangeTheyReachInTheActiveFile() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        editor.vcsStatus(Map.of(), Map.of("src/Main.java", Optional.of("class Original {}\n")));

        assertTrue(controller.handle(KeyActions.VCS_NEXT_CHANGE, () -> { }));
        assertEquals("Change 1 of 1", editor.status());
        assertTrue(controller.handle(KeyActions.VCS_PREVIOUS_CHANGE, () -> { }));
        assertEquals("Change 1 of 1", editor.status());
    }

    @Test
    void breadcrumbSegmentsRunFromTheProjectRootDownToTheOpenFile() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.refreshNavigation();

        List<StatusBar.Breadcrumb> segments = controller.navigationSegments();
        assertEquals(List.of(project.getFileName().toString(), "src", "Main.java"),
                segments.stream().map(StatusBar.Breadcrumb::label).toList());
        assertEquals(project.resolve("src/Main.java"), segments.getLast().path());
        assertEquals(icons.iconFor("Main.java"), segments.getLast().icon());
        assertNull(segments.getFirst().icon());
        assertNull(segments.get(1).icon());
    }

    @Test
    void tabSelectionWrapsAroundTheOpenDocumentsAndReportsTheActiveOne() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.openFile(project.resolve("src/Util.java"), 0);

        controller.selectEditorTab(true);
        assertEquals(normalized(project.resolve("src/Main.java")), activeFile());
        assertEquals("Editor tab: " + normalized(project.resolve("src/Main.java")), lastStatus().replace('\\', '/'));

        controller.selectEditorTab(false);
        assertEquals(normalized(project.resolve("src/Util.java")), activeFile());
    }

    @Test
    void theExceptionBreakpointActionsToggleTheChoiceAndReportItsNewState() {
        assertTrue(controller.handle(KeyActions.DEBUG_EXCEPTION_CAUGHT, () -> { }));
        assertEquals("Break on caught exceptions: on", lastStatus());
        assertTrue(controller.handle(KeyActions.DEBUG_EXCEPTION_UNCAUGHT, () -> { }));
        assertEquals("Break on uncaught exceptions: off", lastStatus());
        assertEquals(new DebugCapability.ExceptionBreakpoints(false, true), editor.exceptionBreakpoints());
    }

    @Test
    void aProviderRefusalIsReportedOnTheRenderThreadNotOnTheSyncThread() throws Exception {
        BuiltinEditor backed = DebugProviderFixture.editor(project, tempDir.resolve("editor.properties"),
                new DebugProviderFixture.RecordingDebug(true));
        ProjectTreeController projects = new ProjectTreeController(project, new ShellState(), null, null,
                statuses::add, () -> { }, () -> { });
        EditorController withRefusingProvider = new EditorController(project, backed, projects, host(), icons);

        assertTrue(withRefusingProvider.handle(KeyActions.DEBUG_EXCEPTION_CAUGHT, () -> { }));
        Runnable delivered = renderThreadWork.poll(5, TimeUnit.SECONDS);
        assertNotNull(delivered, "the refusal arrives from the sync thread as a render-thread update");
        assertFalse(statuses.contains("Exception breakpoints not applied: adapter refused"));

        delivered.run();
        assertEquals("Exception breakpoints not applied: adapter refused", lastStatus());
    }

    @Test
    void closingTheLastTabReportsTheEmptyEditor() {
        controller.openFile(project.resolve("src/Main.java"), 0);

        controller.closeActiveTab();
        assertTrue(editor.tabs().isEmpty());
        assertEquals("Tab closed", lastStatus());

        controller.closeActiveTab();
        assertEquals("No editor tab is open", lastStatus());
    }

    @Test
    void openingAProjectFileReportsItAndRefreshesVersionControl() {
        controller.openFile(project.resolve("src/Util.java"), 0);

        assertEquals("Opened src/Util.java", lastStatus().replace('\\', '/'));
        assertEquals(1, vcsRefreshes);
    }

    @Test
    void openingAFileOutsideTheProjectFailsWithoutTouchingVersionControl() {
        controller.openFile(tempDir.resolve("outside.txt"), 0);

        assertTrue(lastStatus().startsWith("The file is outside the project"), lastStatus());
        assertEquals(0, vcsRefreshes);
        assertTrue(editor.tabs().isEmpty());
    }

    @Test
    void theNavigationBarNeedsAnOpenFileAndTakesFocusWhenItHasOne() {
        controller.focusNavigationBar();
        assertFalse(controller.navigationBarFocused());
        assertEquals("Open a project file to navigate its path", lastStatus());

        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.focusNavigationBar();
        assertTrue(controller.navigationBarFocused());
        assertEquals(List.of(StatusBarElement.ID), focusTargets);
    }

    @Test
    void anEditorActionClosesTheOverlaysBeforeItRuns() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        List<Boolean> focusedWhenClosed = new ArrayList<>();

        assertTrue(controller.handle(KeyActions.FOCUS_NAVIGATION_BAR,
                () -> focusedWhenClosed.add(controller.navigationBarFocused())));

        assertEquals(List.of(false), focusedWhenClosed);
        assertTrue(controller.navigationBarFocused());
    }

    @Test
    void anActionOutsideTheEditorIsNotHandledAndClosesNothing() {
        AtomicInteger closes = new AtomicInteger();

        assertFalse(controller.handle(KeyActions.VCS_COMMIT, closes::incrementAndGet));
        assertEquals(0, closes.get());
    }

    @Test
    void nextProblemReportsAnActiveFileWithoutProblems() {
        controller.openFile(project.resolve("src/Main.java"), 0);

        assertTrue(controller.handle(KeyActions.NEXT_PROBLEM, () -> { }));
        assertEquals("No problems in the active file", lastStatus());
    }

    @Test
    void previousProblemReportsAnActiveFileWithoutProblems() {
        controller.openFile(project.resolve("src/Main.java"), 0);

        assertTrue(controller.handle(KeyActions.PREVIOUS_PROBLEM, () -> { }));
        assertEquals("No problems in the active file", lastStatus());
    }

    @Test
    void problemActionsCycleInBothDirectionsAndWrapAtTheEnds() throws IOException {
        Path file = project.resolve("src/Lines.java");
        Files.writeString(file, "one\ntwo\nthree\nfour\n");
        Path realFile = file.toRealPath();
        controller.openFile(realFile, 0);
        editor.setDiagnostics(List.of(problemAt(realFile, 0), problemAt(realFile, 1), problemAt(realFile, 3)));

        assertTrue(controller.handle(KeyActions.PREVIOUS_PROBLEM, () -> { }));
        assertEquals(3, caretLine(), "previous from the start wraps to the last problem");
        assertTrue(lastStatus().contains("problem at 3"));
        assertTrue(controller.handle(KeyActions.PREVIOUS_PROBLEM, () -> { }));
        assertEquals(1, caretLine());
        assertTrue(controller.handle(KeyActions.NEXT_PROBLEM, () -> { }));
        assertEquals(3, caretLine(), "next after previous returns to the problem previous left");
        assertTrue(controller.handle(KeyActions.NEXT_PROBLEM, () -> { }));
        assertEquals(0, caretLine(), "next from the last problem wraps to the first");
        assertTrue(lastStatus().contains("problem at 0"));
    }

    private int caretLine() {
        return editor.activeDocument().orElseThrow().line();
    }

    private static Diagnostic problemAt(Path file, int line) {
        return new Diagnostic(file, line, 0, line, 1, Severity.ERROR, "test", "problem at " + line);
    }

    @Test
    void openingSavingAndClosingAFileAskForAFreshDiagnosticsRead() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        assertEquals(1, diagnosticsRefreshes);

        controller.saveActiveFile();
        assertEquals(2, diagnosticsRefreshes);

        controller.closeActiveTab();
        assertEquals(3, diagnosticsRefreshes);
    }

    @Test
    void namedBreakpointActionClosesOverlaysAndTargetsTheCaretLine() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        List<Boolean> focusedWhenClosed = new ArrayList<>();

        assertTrue(controller.handle(KeyActions.TOGGLE_BREAKPOINT,
                () -> focusedWhenClosed.add(editor.activeDocument().isPresent())));

        assertEquals(List.of(true), focusedWhenClosed);
        assertEquals("Breakpoint toggled at line 1", lastStatus());
    }

    @Test
    void severalDefinitionsOpenThePopupInsteadOfTheFirstAndEnterOpensTheChosenOne() throws Exception {
        Path caller = caretOnHelperCall();
        Path first = project.resolve("src/Util.java").toRealPath();
        Path second = Files.writeString(project.resolve("src/Other.java"), "one\ntwo\nvoid helper() {}\n").toRealPath();
        navigation = new FakeNavigation(
                List.of(new Location(first, 0, 6), new Location(second, 2, 5), new Location(caller, 4, 0)), List.of());

        controller.navigateToSymbol(false);
        awaitNavigation();

        assertTrue(controller.navigationTargets().isOpen());
        assertEquals(3, controller.navigationTargets().view().rows().size());
        assertEquals("Choose Declaration", controller.navigationTargets().view().title());
        assertEquals(caller.toString(), editor.activeDocument().orElseThrow().file(),
                "the first location is not opened while the popup lists the choices");

        controller.pressNavigationTargets(OverlayKey.DOWN, 0);
        controller.pressNavigationTargets(OverlayKey.ENTER, 0);

        assertFalse(controller.navigationTargets().isOpen());
        assertEquals(second.toString(), editor.activeDocument().orElseThrow().file());
        assertEquals(2, caretLine());
    }

    @Test
    void aSingleDefinitionStillJumpsWithoutThePopup() throws Exception {
        caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        navigation = new FakeNavigation(List.of(new Location(util, 0, 6)), List.of());

        controller.navigateToSymbol(false);
        awaitNavigation();

        assertFalse(controller.navigationTargets().isOpen());
        assertEquals(util.toString(), editor.activeDocument().orElseThrow().file());
    }

    @Test
    void aDefinitionOnTheCaretListsTheUsagesOfTheDeclaration() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        navigation = new FakeNavigation(List.of(new Location(caller, 1, 0)),
                List.of(new Location(util, 0, 0), new Location(caller, 3, 0)));

        controller.navigateToSymbol(false);
        awaitNavigation();

        assertEquals(List.of(false), navigation.includeDeclaration, "the usages are asked without the declaration");
        assertTrue(controller.navigationTargets().isOpen());
        assertEquals("Usages of helper", controller.navigationTargets().view().title());
        assertEquals(2, controller.navigationTargets().view().rows().size());
        assertEquals(caller.toString(), editor.activeDocument().orElseThrow().file());
    }

    @Test
    void aDefinitionLaterOnTheSameLineIsNotTheDeclarationItself() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        navigation = new FakeNavigation(List.of(new Location(caller, 1, 20), new Location(util, 0, 6)), List.of());

        controller.navigateToSymbol(false);
        awaitNavigation();

        assertTrue(navigation.includeDeclaration.isEmpty(), "no usages are asked for a definition elsewhere");
        assertEquals("Choose Declaration", controller.navigationTargets().view().title());
    }

    @Test
    void aDeclarationWithoutUsagesSaysSo() throws Exception {
        Path caller = caretOnHelperCall();
        navigation = new FakeNavigation(List.of(new Location(caller, 1, 0)), List.of());

        controller.navigateToSymbol(false);
        awaitNavigation();

        assertFalse(controller.navigationTargets().isOpen());
        assertEquals("No usages found", lastStatus());
    }

    @Test
    void findUsagesHandsEveryUsageToTheFindWindowAndLeavesThePopupClosed() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        findWindowShown = true;
        navigation = new FakeNavigation(List.of(),
                List.of(new Location(caller, 1, 0), new Location(caller, 3, 0), new Location(util, 0, 0)));

        controller.navigateToSymbol(true);
        awaitNavigation();

        assertFalse(controller.navigationTargets().isOpen());
        assertEquals(1, usageSearches.size());
        UsageSearch search = usageSearches.getFirst();
        assertEquals("helper", search.symbol());
        assertEquals(3, search.usages().size());
        assertEquals("Usages of helper in 2 files (3)", search.header());
        assertEquals("Usages of helper in 2 files (3)", lastStatus());
    }

    @Test
    void findUsagesFallsBackToThePopupWhenThereIsNoFindWindow() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        navigation = new FakeNavigation(List.of(), List.of(new Location(caller, 3, 0), new Location(util, 0, 0)));

        controller.navigateToSymbol(true);
        awaitNavigation();

        assertTrue(usageSearches.isEmpty());
        assertEquals("Usages of helper", controller.navigationTargets().view().title());
        assertEquals(2, controller.navigationTargets().view().rows().size());
    }

    @Test
    void findUsagesWithoutResultsKeepsTheNoUsagesFoundStatus() throws Exception {
        caretOnHelperCall();
        findWindowShown = true;
        navigation = new FakeNavigation(List.of(), List.of());

        controller.navigateToSymbol(true);
        awaitNavigation();

        assertTrue(usageSearches.isEmpty());
        assertEquals("No usages found", lastStatus());
    }

    @Test
    void theRowsPreviewTheSourceLineFromTheOpenDocumentOrFromTheHostAndMarkTheSymbol() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        readable.put(util, "class Util {\n    int x = helper();\n}\n");
        findWindowShown = true;
        navigation = new FakeNavigation(List.of(), List.of(new Location(caller, 3, 0), new Location(util, 1, 12)));

        controller.navigateToSymbol(true);
        awaitNavigation();

        List<NavigationTarget> usages = usageSearches.getFirst().usages();
        assertEquals("helper();", usages.get(0).preview());
        assertEquals(0, usages.get(0).matchStart());
        assertEquals("int x = helper();", usages.get(1).preview());
        assertEquals(8, usages.get(1).matchStart(), "the range is moved by the trimmed indentation");
        assertEquals(6, usages.get(1).matchLength());
        assertEquals("src", usages.get(1).directory());
    }

    @Test
    void aGoToDefinitionKeyPressReturnsAtOnceAndNavigatesWhenTheServerAnswers() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        BlockingNavigation blocking = new BlockingNavigation(List.of(new Location(util, 0, 6)), List.of());
        navigation = blocking;

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> controller.navigateToSymbol(false));

        assertTrue(blocking.entered.await(5, TimeUnit.SECONDS), "the language server is asked off the calling thread");
        assertEquals("Waiting for the language server: Go to Definition…", lastStatus());
        assertEquals(caller.toString(), editor.activeDocument().orElseThrow().file());

        blocking.release.countDown();
        awaitNavigation();

        assertEquals(util.toString(), editor.activeDocument().orElseThrow().file());
    }

    @Test
    void escapeCancelsAPendingNavigationAndTheLateAnswerIsDropped() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = project.resolve("src/Util.java").toRealPath();
        BlockingNavigation blocking = new BlockingNavigation(List.of(new Location(util, 0, 6)), List.of());
        navigation = blocking;
        controller.navigateToSymbol(false);
        assertTrue(blocking.entered.await(5, TimeUnit.SECONDS));

        assertTrue(controller.cancelPendingNavigation());
        assertEquals("Go to Definition cancelled", lastStatus());

        blocking.release.countDown();
        runNextDeliveredUpdate();

        assertFalse(controller.navigationPending());
        assertEquals(caller.toString(), editor.activeDocument().orElseThrow().file());
    }

    private static final String PEEKED = "class Util {\n    int before;\n\n"
            + "    void helper() {\n        body();\n    }\n}\n";

    private Path peekedUtil() throws IOException {
        Path util = Files.writeString(project.resolve("src/Util.java"), PEEKED).toRealPath();
        readable.put(util, PEEKED);
        return util;
    }

    private void peek() throws InterruptedException {
        assertTrue(controller.handle(KeyActions.QUICK_DEFINITION, () -> { }));
        awaitNavigation();
    }

    private List<String> peekedLines() {
        return controller.quickDefinition().view().orElseThrow().target().lines();
    }

    @Test
    void quickDefinitionShowsTheMethodBodyAndLeavesTheDocumentAndCaretAlone() throws Exception {
        Path caller = caretOnHelperCall();
        Path util = peekedUtil();
        navigation = new FakeNavigation(List.of(new Location(util, 3, 9)), List.of());
        navigation.answerSymbols(file -> List.of(new NavigationCapability.DocumentSymbol("Util", 5, 0, 0, 6, 1,
                0, 6, 0, 10, List.of(new NavigationCapability.DocumentSymbol("helper", 6, 3, 4, 5, 5,
                        3, 9, 3, 15, List.of())))));

        peek();

        assertEquals(List.of("    void helper() {", "        body();", "    }"), peekedLines());
        assertEquals("Util.java:4", controller.quickDefinition().view().orElseThrow().target().header());
        assertEquals(caller.toString(), editor.activeDocument().orElseThrow().file());
        assertEquals(1, caretLine());
        assertEquals(1, editor.tabs().size());
    }

    @Test
    void quickDefinitionWithoutSymbolsShowsTheLinesFromTheTargetLine() throws Exception {
        caretOnHelperCall();
        Path util = peekedUtil();
        navigation = new FakeNavigation(List.of(new Location(util, 3, 9)), List.of());

        peek();

        assertEquals(List.of("    void helper() {", "        body();", "    }", "}"), peekedLines());
    }

    @Test
    void enterInQuickDefinitionOpensTheFileAtTheTargetLine() throws Exception {
        caretOnHelperCall();
        Path util = peekedUtil();
        navigation = new FakeNavigation(List.of(new Location(util, 3, 9)), List.of());
        peek();

        controller.pressQuickDefinition(OverlayKey.ENTER, false);

        assertFalse(controller.quickDefinition().isOpen());
        assertEquals(util.toString(), editor.activeDocument().orElseThrow().file());
        assertEquals(3, caretLine());
    }

    @Test
    void altLeftAndRightPageBetweenDeclarations() throws Exception {
        caretOnHelperCall();
        Path util = peekedUtil();
        navigation = new FakeNavigation(List.of(new Location(util, 1, 4), new Location(util, 3, 9)), List.of());
        peek();

        controller.pressQuickDefinition(OverlayKey.RIGHT, false);
        assertEquals(0, controller.quickDefinition().view().orElseThrow().index(), "Right alone does not page");
        controller.pressQuickDefinition(OverlayKey.LEFT, true);

        assertEquals(1, controller.quickDefinition().view().orElseThrow().index());
        assertEquals("Util.java:4", controller.quickDefinition().view().orElseThrow().target().header());
    }

    @Test
    void aLibrarySourceIsShownFromTheProviderAndEnterSaysWhyItDoesNotOpen() throws Exception {
        Path caller = caretOnHelperCall();
        String uri = "jdt://contents/rt.jar/java.util/ArrayList.class?=fake";
        navigation = new FakeNavigation(List.of(new Location(Path.of("ArrayList.class"), 1, 0, uri)), List.of());
        navigation.answerLibrarySource("package java.util;\npublic class ArrayList {\n}\n");
        peek();

        assertEquals(List.of("public class ArrayList {", "}"), peekedLines());
        controller.pressQuickDefinition(OverlayKey.ENTER, false);

        assertTrue(controller.quickDefinition().isOpen());
        assertEquals("ArrayList.class:2 is outside the project, so the editor cannot open it", lastStatus());
        assertEquals(caller.toString(), editor.activeDocument().orElseThrow().file());
    }

    @Test
    void quickDefinitionWithoutALocationSaysWhy() throws Exception {
        caretOnHelperCall();
        navigation = new FakeNavigation(List.of(), List.of());

        peek();

        assertFalse(controller.quickDefinition().isOpen());
        assertEquals(QuickDefinitionLoader.NO_DEFINITION, lastStatus());
    }

    @Test
    void aQuickDefinitionAnswerAfterTheCaretMovedIsDropped() throws Exception {
        caretOnHelperCall();
        Path util = peekedUtil();
        navigation = new FakeNavigation(List.of(new Location(util, 3, 9)), List.of());

        assertTrue(controller.handle(KeyActions.QUICK_DEFINITION, () -> { }));
        editor.goToLine(3, 1);
        awaitNavigation();

        assertFalse(controller.quickDefinition().isOpen());
        assertEquals("Quick Definition dropped: the caret moved", lastStatus());
    }

    private Path caretOnHelperCall() throws IOException {
        Path caller = Files.writeString(project.resolve("src/Caller.java"),
                "class Caller {\nhelper();\n}\nhelper();\nhelper();\n").toRealPath();
        controller.openFile(caller, 1);
        return caller;
    }

    private static class FakeNavigation implements NavigationCapability {

        private final List<Location> definitions;
        private final List<Location> usages;
        private final List<Boolean> includeDeclaration = new ArrayList<>();
        private SymbolAnswer symbols = file -> List.of();
        private String librarySource = "";

        FakeNavigation(List<Location> definitions, List<Location> usages) {
            this.definitions = definitions;
            this.usages = usages;
        }

        void answerSymbols(SymbolAnswer answer) {
            this.symbols = answer;
        }

        void answerLibrarySource(String source) {
            this.librarySource = source;
        }

        @Override
        public CapabilityResult<String> externalSource(Location location) {
            return CapabilityResult.ok(librarySource);
        }

        @Override
        public CapabilityResult<List<Location>> definition(SourcePosition position) {
            return CapabilityResult.ok(definitions);
        }

        @Override
        public CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration) {
            this.includeDeclaration.add(includeDeclaration);
            return CapabilityResult.ok(usages);
        }

        @Override
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
            try {
                return CapabilityResult.ok(symbols.answer(file));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return CapabilityResult.failed(new CapabilityFailure("dropped", "the symbol request was interrupted"));
            }
        }

        @Override
        public CapabilityResult<List<WorkspaceSymbol>> workspaceSymbols(String query) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public String identifier() {
            return "fake";
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }

        @Override
        public String provenance() {
            return "test";
        }
    }

    private static final class BlockingNavigation extends FakeNavigation {

        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        private BlockingNavigation(List<Location> definitions, List<Location> usages) {
            super(definitions, usages);
        }

        @Override
        public CapabilityResult<List<Location>> definition(SourcePosition position) {
            return block(() -> super.definition(position));
        }

        @Override
        public CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration) {
            return block(() -> super.references(position, includeDeclaration));
        }

        private CapabilityResult<List<Location>> block(Supplier<CapabilityResult<List<Location>>> answer) {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    return CapabilityResult.failed(
                            new CapabilityFailure("timeout", "the language server did not answer"));
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return CapabilityResult.failed(
                        new CapabilityFailure("dropped", "the navigation request was interrupted"));
            }
            return answer.get();
        }
    }

    @Test
    void lastEditLocationReopensTheEditedFileAfterAJumpToAnotherFile() throws IOException {
        Files.writeString(project.resolve("src/Main.java"), "class Main {\n\n\n\n\n\n}\n");
        controller.openFile(project.resolve("src/Main.java"), 4);
        editor.insert("x");
        int editedLine = editor.activeDocument().orElseThrow().line();
        controller.openFile(project.resolve("src/Util.java"), 0);

        controller.navigateLastEdit();

        BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
        assertEquals("Main.java", Path.of(document.file()).getFileName().toString());
        assertEquals(editedLine, document.line());
    }

    @Test
    void viewBreakpointsListsTheBreakpointsOfEveryFileAndEnterOpensTheChosenOne() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        assertTrue(editor.toggleBreakpointAtCaret());
        controller.openFile(project.resolve("src/Util.java"), 0);
        assertTrue(editor.toggleBreakpointAtCaret());

        controller.openBreakpoints();

        List<BreakpointsModel.Row> rows = controller.breakpoints().view().rows();
        assertEquals(List.of(Path.of("src/Main.java").toString(), Path.of("src/Util.java").toString()),
                rows.stream().map(BreakpointsModel.Row::relativePath).toList());
        assertEquals("class Util {}", rows.get(1).text());
        controller.breakpointCommand(new BreakpointsModel.Command(BreakpointsModel.Action.OPEN, rows.getFirst()));
        assertEquals("Main.java", Path.of(editor.activeDocument().orElseThrow().file()).getFileName().toString());
    }

    @Test
    void removingFromTheBreakpointPopupDropsTheBreakpointAndKeepsThePopupOpen() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        assertTrue(editor.toggleBreakpointAtCaret());
        controller.openFile(project.resolve("src/Util.java"), 0);
        assertTrue(editor.toggleBreakpointAtCaret());
        controller.openBreakpoints();
        BreakpointsModel.Row main = controller.breakpoints().view().rows().getFirst();

        controller.breakpointCommand(new BreakpointsModel.Command(BreakpointsModel.Action.REMOVE, main));

        assertTrue(controller.breakpoints().isOpen());
        assertEquals(List.of(Path.of("src/Util.java").toString()),
                controller.breakpoints().view().rows().stream().map(BreakpointsModel.Row::relativePath).toList());
        controller.openFile(project.resolve("src/Main.java"), 0);
        assertTrue(editor.breakpointAtCaret().isEmpty());
    }

    @Test
    void spaceDisablesTheSelectedBreakpointInThePopupAndShowsItAsDisabled() {
        controller.openFile(project.resolve("src/Main.java"), 0);
        assertTrue(editor.toggleBreakpointAtCaret());
        controller.openBreakpoints();
        BreakpointsModel.Row row = controller.breakpoints().view().rows().getFirst();

        controller.breakpointCommand(new BreakpointsModel.Command(BreakpointsModel.Action.TOGGLE, row));

        BreakpointsModel.Row shown = controller.breakpoints().view().rows().getFirst();
        assertFalse(shown.breakpoint().enabled());
        assertEquals("disabled", shown.stateLabel());
    }

    @Test
    void theBookmarkKeyTogglesTheCaretLineAndTheMnemonicToggleGivesTheFirstFreeMnemonic() throws IOException {
        Files.writeString(project.resolve("src/Main.java"), "class Main {\n\n\n\n\n\n}\n");
        controller.openFile(project.resolve("src/Main.java"), 4);

        assertTrue(controller.handle(KeyActions.TOGGLE_BOOKMARK, () -> { }));
        assertEquals(List.of(4), bookmarkLines());
        assertEquals("Bookmark added at line 5", lastStatus());

        controller.openFile(project.resolve("src/Main.java"), 2);
        assertTrue(controller.handle(KeyActions.TOGGLE_BOOKMARK_WITH_MNEMONIC, () -> { }));
        assertEquals(List.of(2, 4), bookmarkLines());
        assertEquals(List.of("0", ""), editor.bookmarks().stream().map(Bookmark::mnemonic).toList());

        controller.openFile(project.resolve("src/Main.java"), 4);
        assertTrue(controller.handle(KeyActions.TOGGLE_BOOKMARK, () -> { }));
        assertEquals(List.of(2), bookmarkLines());
    }

    @Test
    void theBookmarksPopupEnterOpensTheChosenFileAndLineAndDeleteRemovesTheSelectedBookmark() throws IOException {
        Files.writeString(project.resolve("src/Main.java"), "class Main {\n\n\n\n\n\n}\n");
        controller.openFile(project.resolve("src/Main.java"), 4);
        controller.handle(KeyActions.TOGGLE_BOOKMARK, () -> { });
        controller.openFile(project.resolve("src/Util.java"), 0);
        controller.handle(KeyActions.TOGGLE_BOOKMARK, () -> { });

        assertTrue(controller.handle(KeyActions.SHOW_BOOKMARKS, () -> { }));
        assertTrue(controller.bookmarks().isOpen());
        controller.bookmarks().press(OverlayKey.ENTER, 0).ifPresent(controller::bookmarkChoice);

        BuiltinEditor.DocumentView opened = editor.activeDocument().orElseThrow();
        assertEquals("Main.java", Path.of(opened.file()).getFileName().toString());
        assertEquals(4, opened.line());

        controller.handle(KeyActions.SHOW_BOOKMARKS, () -> { });
        controller.bookmarks().press(OverlayKey.DOWN, 0);
        controller.bookmarks().remove().ifPresent(controller::bookmarkChoice);

        assertEquals(List.of(4), bookmarkLines());
        assertEquals("Main.java", editor.bookmarks().get(0).file().getFileName().toString());
    }

    @Test
    void aBookmarkFollowsTheLinesInsertedAboveIt() throws IOException {
        Files.writeString(project.resolve("src/Main.java"), "class Main {\n\n\n\n\n\n}\n");
        controller.openFile(project.resolve("src/Main.java"), 4);
        controller.handle(KeyActions.TOGGLE_BOOKMARK, () -> { });
        controller.openFile(project.resolve("src/Main.java"), 0);

        editor.insert("\n");

        assertEquals(List.of(5), bookmarkLines());
    }

    @Test
    void undoBringsABookmarkBackToTheLineItHadBeforeTheEditThatMovedIt() throws IOException {
        Files.writeString(project.resolve("src/Main.java"), "class Main {\n\n\n\n\n\n}\n");
        controller.openFile(project.resolve("src/Main.java"), 4);
        controller.handle(KeyActions.TOGGLE_BOOKMARK, () -> { });
        controller.openFile(project.resolve("src/Main.java"), 0);
        editor.insert("\n");
        assertEquals(List.of(5), bookmarkLines());

        assertTrue(editor.undo());

        assertEquals(List.of(4), bookmarkLines());
    }

    @Test
    void theBookmarksAreRestoredByANewEditorOnTheSameSessionFile() throws IOException {
        Files.writeString(project.resolve("src/Main.java"), "class Main {\n\n\n\n\n\n}\n");
        Path session = tempDir.resolve("session.properties");
        BuiltinEditor first = new BuiltinEditor(project, session, () -> null);
        first.open(new OpenRequest(project.resolve("src/Main.java"), 4));
        first.toggleBookmarkAtCaret(false);

        BuiltinEditor restarted = new BuiltinEditor(project, session, () -> null);
        restarted.restoreSession();

        assertEquals(List.of(4), restarted.bookmarks().stream().map(Bookmark::line).toList());
    }

    private List<Integer> bookmarkLines() {
        return editor.bookmarks().stream().map(Bookmark::line).toList();
    }

    @Test
    void aSymbolServerThatHoldsItsAnswerDoesNotHoldTheFrame() throws Exception {
        CountDownLatch serverAnswer = new CountDownLatch(1);
        navigation = new FakeNavigation(List.of(), List.of());
        navigation.answerSymbols(file -> {
            serverAnswer.await(10, TimeUnit.SECONDS);
            return List.of(classSymbol("Main"));
        });

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            controller.openFile(project.resolve("src/Main.java"), 0);
            controller.refreshNavigation();
        });
        assertEquals(List.of(project.getFileName().toString(), "src", "Main.java"), breadcrumbLabels());

        serverAnswer.countDown();
        runNextDeliveredUpdate();
        controller.refreshNavigation();
        assertEquals(List.of(project.getFileName().toString(), "src", "Main.java", "Main"), breadcrumbLabels());
    }

    @Test
    void aLateSymbolAnswerNeverReplacesTheNewerOne() throws Exception {
        CountDownLatch lateAnswer = new CountDownLatch(1);
        CountDownLatch holding = new CountDownLatch(1);
        AtomicBoolean firstMainRequest = new AtomicBoolean(true);
        navigation = new FakeNavigation(List.of(), List.of());
        navigation.answerSymbols(file -> {
            if (file.endsWith("Main.java") && firstMainRequest.getAndSet(false)) {
                holding.countDown();
                lateAnswer.await(10, TimeUnit.SECONDS);
                return List.of(classSymbol("Late"));
            }
            return List.of(classSymbol("Fresh"));
        });
        List<String> expected = List.of(project.getFileName().toString(), "src", "Main.java", "Fresh");

        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.refreshNavigation();
        assertTrue(holding.await(5, TimeUnit.SECONDS), "the first request is held by the server");
        controller.openFile(project.resolve("src/Util.java"), 0);
        controller.refreshNavigation();
        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.refreshNavigation();
        runNextDeliveredUpdate();
        runNextDeliveredUpdate();
        controller.refreshNavigation();
        assertEquals(expected, breadcrumbLabels());

        lateAnswer.countDown();
        runNextDeliveredUpdate();
        controller.refreshNavigation();
        assertEquals(expected, breadcrumbLabels());
    }

    @Test
    void reopeningAClosedFileRequestsItsSymbolsAgain() throws Exception {
        navigation = new FakeNavigation(List.of(), List.of());
        navigation.answerSymbols(file -> List.of(classSymbol("Main")));
        List<String> expected = List.of(project.getFileName().toString(), "src", "Main.java", "Main");

        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.refreshNavigation();
        runNextDeliveredUpdate();
        controller.refreshNavigation();
        assertEquals(expected, breadcrumbLabels());

        controller.closeActiveTab();
        controller.openFile(project.resolve("src/Main.java"), 0);
        controller.refreshNavigation();
        runNextDeliveredUpdate();
        controller.refreshNavigation();
        assertEquals(expected, breadcrumbLabels());
    }

    private void runNextDeliveredUpdate() throws InterruptedException {
        Runnable update = renderThreadWork.poll(5, TimeUnit.SECONDS);
        assertNotNull(update, "the symbol answer reaches the render thread");
        update.run();
    }

    private void awaitNavigation() throws InterruptedException {
        while (controller.navigationPending()) {
            runNextDeliveredUpdate();
        }
    }

    private List<String> breadcrumbLabels() {
        return controller.navigationSegments().stream().map(StatusBar.Breadcrumb::label).toList();
    }

    private static NavigationCapability.DocumentSymbol classSymbol(String name) {
        return new NavigationCapability.DocumentSymbol(name, 5, 0, 0, 9, 0, 0, 6, 0, 6 + name.length(), List.of());
    }

    @FunctionalInterface
    private interface SymbolAnswer {

        List<NavigationCapability.DocumentSymbol> answer(Path file) throws InterruptedException;
    }

    private EditorController.Host host() {
        return new EditorController.Host() {
            @Override
            public void status(String message) {
                statuses.add(message);
            }

            @Override
            public void deliverToRenderThread(Runnable update) {
                renderThreadWork.add(update);
            }

            @Override
            public NavigationCapability navigationProvider() {
                return navigation;
            }

            @Override
            public void refreshVcs() {
                vcsRefreshes++;
            }

            @Override
            public void refreshProjectTree() {
            }

            @Override
            public void refreshDiagnostics() {
                diagnosticsRefreshes++;
            }

            @Override
            public void requestProjectFocus() {
            }

            @Override
            public void releaseCapture() {
            }

            @Override
            public void takeFocus(String elementId) {
                focusTargets.add(elementId);
            }

            @Override
            public Optional<String> readText(Path file) {
                return Optional.ofNullable(readable.get(file));
            }

            @Override
            public void openNavigationTargets(Runnable opener) {
                opener.run();
            }

            @Override
            public void openFileStructure(Runnable opener) {
                opener.run();
            }

            @Override
            public void openQuickDefinition(Runnable opener) {
                opener.run();
            }

            @Override
            public void openRecentLocations(Runnable opener) {
                opener.run();
            }

            @Override
            public void openBreakpoints(Runnable opener) {
                opener.run();
            }

            @Override
            public void openBookmarks(Runnable opener) {
                opener.run();
            }

            @Override
            public boolean showUsages(UsageSearch search) {
                if (findWindowShown) {
                    usageSearches.add(search);
                }
                return findWindowShown;
            }
        };
    }

    private String activeFile() {
        return editor.activeDocument().orElseThrow().file().replace('\\', '/');
    }

    private String lastStatus() {
        return statuses.getLast();
    }

    private static String normalized(Path path) {
        return path.toString().replace('\\', '/');
    }
}
