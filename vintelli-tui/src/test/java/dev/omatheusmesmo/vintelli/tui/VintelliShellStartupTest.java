package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.TerminalCapability;
import dev.omatheusmesmo.vintelli.api.capability.TerminalSession;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.api.dependencies.ProjectDependencyGraph;
import dev.omatheusmesmo.vintelli.api.dependencies.ProjectDependencyGraphProvider;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch;
import dev.omatheusmesmo.vintelli.tui.keymap.Keymap;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VintelliShellStartupTest {

    private static final Rect VIEWPORT = new Rect(0, 0, 160, 40);
    private static final Duration DEADLINE = Duration.ofSeconds(5);

    @TempDir
    Path project;

    @Test
    void theVcsStatusIsReadOnlyAfterTheFirstFrameIsDrawn() throws Exception {
        GatedVcs vcs = new GatedVcs();
        VintelliShell shell = startupShell(null, new CountingGraphProvider(), vcs);
        assertEquals(0, vcs.statusCalls.get(), "the constructor must not read the repository");
        shell.useUiWorkQueue(new UiWorkQueue());
        AtomicInteger redraws = new AtomicInteger();
        shell.bindRedraw(redraws::incrementAndGet);

        renderFirstFrame(shell);
        try {
            awaitUntil(() -> vcs.statusCalls.get() > 0);
            assertFalse(shell.status().startsWith("VCS: main"), "the status is still held: " + shell.status());
        } finally {
            vcs.release();
        }
        awaitUntil(() -> shell.status().startsWith("VCS: main"));
        assertTrue(shell.status().startsWith("VCS: main"), shell.status());
        awaitUntil(() -> redraws.get() > 0);
        assertTrue(redraws.get() > 0, "publishing the status asks for a frame without a key press");
        awaitUntil(() -> text(renderFirstFrame(shell)).contains("main"));
        assertTrue(text(renderFirstFrame(shell)).contains("main"), "the branch appears on a later frame");
    }

    @Test
    void theFirstFrameShowsTheProjectLoadingLabelBeforeTheScanEnds() {
        CountingSearch search = new CountingSearch(ProjectTreeTest.fakeSearch(project));
        VintelliShell shell = startupShell(search, null, null);
        String first = text(renderFirstFrame(shell));
        assertTrue(first.contains("Loading project files"), first);
    }

    @Test
    void theProjectScanAndTheDependencyGraphStartAfterTheFirstFrame() throws Exception {
        CountingSearch search = new CountingSearch(ProjectTreeTest.fakeSearch(project));
        CountingGraphProvider graphs = new CountingGraphProvider();
        VintelliShell shell = startupShell(search, graphs, null);
        assertEquals(0, search.listings.get(), "the project scan must wait for the first frame");
        assertEquals(0, graphs.reads.get(), "the dependency graph must wait for the first frame");

        renderFirstFrame(shell);

        awaitUntil(() -> search.listings.get() > 0 && graphs.reads.get() > 0);
        assertTrue(search.listings.get() > 0, "the project scan starts once the first frame is drawn");
        assertTrue(graphs.reads.get() > 0, "the dependency graph starts once the first frame is drawn");
    }

    @Test
    void theProjectScanAsksForAFrameWhenItEnds() throws Exception {
        CountDownLatch scan = new CountDownLatch(1);
        CountingSearch search = new CountingSearch(ProjectTreeTest.fakeSearch(project), scan);
        assertAsksForAFrame(startupShell(search, null, null), scan, () -> search.listings.get() > 0);
    }

    @Test
    void theDependencyGraphAsksForAFrameWhenItIsRead() throws Exception {
        CountDownLatch read = new CountDownLatch(1);
        CountingGraphProvider graphs = new CountingGraphProvider(read);
        assertAsksForAFrame(startupShell(null, graphs, null), read, () -> graphs.reads.get() > 0);
    }

    @Test
    void aLiveTerminalSessionKeepsAskingForFramesBecauseItHasNoOutputListener() {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        TerminalToolWindow terminal = new TerminalToolWindow(() -> themes, liveTerminal());
        List<ToolWindow> windows = new ToolWindowRegistry(List.of(terminal)).toolWindows();
        VintelliShell shell = new VintelliShell(ShellConfig.of(windows, new ShellState(), themes)
                .withKeymapSupplier(() -> Keymap.defaultKeymap(windows))
                .withNavigationProviders(List.of())
                .withVcsProviders(List.of()));
        shell.useUiWorkQueue(new UiWorkQueue());
        AtomicInteger redraws = new AtomicInteger();
        shell.bindRedraw(redraws::incrementAndGet);
        renderFirstFrame(shell);
        shell.tickAnimations();
        assertEquals(0, redraws.get(), "without a session nothing can change between events");

        terminal.handleKey(KeyEvent.ofKey(KeyCode.ENTER));
        renderFirstFrame(shell);
        shell.tickAnimations();

        assertTrue(redraws.get() > 0, "output of a live session reaches the screen without a key press");
    }

    private static void assertAsksForAFrame(VintelliShell shell, CountDownLatch load, BooleanSupplier loading)
            throws InterruptedException {
        shell.useUiWorkQueue(new UiWorkQueue());
        AtomicInteger redraws = new AtomicInteger();
        shell.bindRedraw(redraws::incrementAndGet);

        renderFirstFrame(shell);
        try {
            awaitUntil(loading);
            redraws.set(0);
        } finally {
            load.countDown();
        }
        awaitUntil(() -> redraws.get() > 0);

        assertTrue(redraws.get() > 0, "the loaded content is drawn without waiting for the idle tick");
    }

    private static void awaitRelease(CountDownLatch gate) {
        try {
            gate.await(DEADLINE.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static CapabilityRegistry liveTerminal() {
        TerminalSession session = stub(TerminalSession.class,
                method -> switch (method) {
                    case "isAlive" -> true;
                    case "output" -> List.of();
                    default -> null;
                });
        TerminalCapability provider = stub(TerminalCapability.class,
                method -> "startSession".equals(method) ? CapabilityResult.ok(session) : null);
        return stub(CapabilityRegistry.class,
                method -> "terminal".equals(method)
                        ? CapabilitySelection.selected(CapabilityType.TERMINAL, provider) : null);
    }

    private static <T> T stub(Class<T> type, Function<String, Object> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, arguments) -> answers.apply(method.getName())));
    }

    private static VintelliShell startupShell(ProjectSearch search, ProjectDependencyGraphProvider graphs,
            VersionControlCapability vcs) {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        List<ToolWindow> windows = new ToolWindowRegistry(List.of(new RunToolWindow(() -> themes),
                new TerminalToolWindow(() -> themes), new ProblemsToolWindow(() -> themes))).toolWindows();
        ShellConfig config = ShellConfig.of(windows, new ShellState(), themes)
                .withKeymapSupplier(() -> Keymap.defaultKeymap(windows))
                .withProjectSearch(search)
                .withNavigationProviders(List.of())
                .withVcsProviders(vcs == null ? List.of() : List.of(vcs));
        if (graphs != null) {
            config = config.withDependencyGraphProviders(List.of(graphs));
        }
        return new VintelliShell(config);
    }

    private static Buffer renderFirstFrame(VintelliShell shell) {
        Buffer buffer = Buffer.empty(VIEWPORT);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(shell.themes().engine());
        Element root = shell.root();
        root.render(Frame.forTesting(buffer), VIEWPORT, context);
        context.registerElement(root, VIEWPORT);
        return buffer;
    }

    private static String text(Buffer buffer) {
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < buffer.height(); row++) {
            for (int x = 0; x < buffer.width(); x++) {
                text.append(buffer.get(x, row).symbol());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private static void awaitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + DEADLINE.toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    private static final class GatedVcs implements VersionControlCapability {
        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger statusCalls = new AtomicInteger();

        void release() {
            released.countDown();
        }

        @Override
        public CapabilityResult<Status> status() {
            statusCalls.incrementAndGet();
            try {
                released.await(DEADLINE.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.ok(new Status("main", 0, 0,
                    List.of(new Entry(State.MODIFIED, "A.java")), false));
        }

        @Override
        public CapabilityResult<String> diff(Path path) {
            return CapabilityResult.ok("");
        }

        @Override
        public CapabilityResult<String> diffWorkingTree() {
            return CapabilityResult.ok("");
        }

        @Override
        public CapabilityResult<Boolean> stage(Path path, boolean confirmed) {
            return CapabilityResult.ok(false);
        }

        @Override
        public CapabilityResult<Boolean> unstage(Path path, boolean confirmed) {
            return CapabilityResult.ok(false);
        }

        @Override
        public CapabilityResult<Boolean> commit(String message, boolean confirmed) {
            return CapabilityResult.ok(false);
        }

        @Override
        public CapabilityResult<Boolean> switchBranch(String branch, boolean confirmed) {
            return CapabilityResult.ok(false);
        }

        @Override
        public String identifier() {
            return "startup-test-vcs";
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }

        @Override
        public String provenance() {
            return "startup test provider";
        }
    }

    private static final class CountingSearch implements ProjectSearch {
        private final ProjectSearch delegate;
        private final AtomicInteger listings = new AtomicInteger();

        private final CountDownLatch gate;

        private CountingSearch(ProjectSearch delegate) {
            this(delegate, new CountDownLatch(0));
        }

        private CountingSearch(ProjectSearch delegate, CountDownLatch gate) {
            this.delegate = delegate;
            this.gate = gate;
        }

        @Override
        public SearchTask files(String query, Consumer<List<FileMatch>> results) {
            return delegate.files(query, results);
        }

        @Override
        public SearchTask text(String query, boolean regex, Consumer<List<TextMatch>> results) {
            return delegate.text(query, regex, results);
        }

        @Override
        public List<Path> listFiles() {
            listings.incrementAndGet();
            awaitRelease(gate);
            return delegate.listFiles();
        }

        @Override
        public List<Path> listDirectories() {
            return delegate.listDirectories();
        }
    }

    private static final class CountingGraphProvider implements ProjectDependencyGraphProvider {
        private final AtomicInteger reads = new AtomicInteger();
        private final CountDownLatch gate;

        private CountingGraphProvider() {
            this(new CountDownLatch(0));
        }

        private CountingGraphProvider(CountDownLatch gate) {
            this.gate = gate;
        }

        @Override
        public boolean supports(Path projectRoot) {
            return true;
        }

        @Override
        public ProjectDependencyGraph read(Path projectRoot) {
            reads.incrementAndGet();
            awaitRelease(gate);
            return new ProjectDependencyGraph(List.of(), false, "test graph");
        }
    }
}
