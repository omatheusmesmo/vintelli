package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.ShellHighlightTarget;
import dev.omatheusmesmo.vintelli.api.ShellUnifiedDiff;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.app.ToolkitTestRunner;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.pilot.Pilot;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The write ports of {@code vintelli-api} push from other threads while the TUI event loop drives the very
 * same shell; {@link PushedTargetShellTest} covers what a push does in the editor. The serialisation tests park
 * one call inside a gated tool window and prove a second call cannot enter before the first returns, so a
 * dropped frame lock fails them deterministically. Offline frames render through {@link VintelliShell#root()},
 * the path the runner draws every frame, so they exercise the locked render pass, not the locked paint helper
 * alone.
 */
class VintelliShellPushTest {

    private static final Rect VIEWPORT = new Rect(0, 0, 80, 24);
    private static final Size SIZE = new Size(VIEWPORT.width(), VIEWPORT.height());
    private static final Duration STARTUP = Duration.ofMillis(100);
    private static final Duration EVENT_WINDOW = Duration.ofMillis(500);

    @Test
    void showsTheStartScreenWhenNothingWasPushed() throws IOException {
        VintelliShell shell = defaultShell();
        Buffer buffer = offlineFrame(shell);

        String screen = bufferText(buffer);
        assertTrue(screen.contains("Go to File"), screen);
        assertTrue(screen.contains("Keymap Help"), screen);
        assertFalse(screen.contains("lands with issue"), screen);
    }

    /**
     * Renders that run outside the toolkit loop must not touch the element
     * registry, so the workers push through the write ports only, which run
     * each update under the frame lock.
     */
    @Test
    void rendersFramesWhileTheEventLoopDrivesTheShell() throws Exception {
        VintelliShell shell = defaultShell();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try (ToolkitTestRunner test = runShell(shell)) {
            Pilot pilot = test.pilot();
            pilot.pause(STARTUP);

            List<Future<?>> workers = new ArrayList<>();
            for (int worker = 0; worker < 4; worker++) {
                workers.add(pool.submit(() -> {
                    for (int step = 0; step < 50; step++) {
                        shell.highlight(new ShellHighlightTarget("src/concurrent.java", step + 1));
                        shell.show(new ShellUnifiedDiff("concurrent.patch", "@@ -1 +1 @@\n-a\n+b\n ctx"));
                    }
                }));
            }
            press(pilot, 'j');
            for (Future<?> worker : workers) {
                worker.get(60, TimeUnit.SECONDS);
            }
            press(pilot, 'x');
        }
        pool.shutdownNow();

        assertTrue(bufferText(offlineFrame(shell)).contains("Built-in editor unavailable"),
                "a shell without an editor says why the pushed content is not shown");
    }

    @Test
    void keyRoutingWaitsForAFrameThatIsBeingDrawn() throws Exception {
        GatedToolWindow window = new GatedToolWindow();
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes()));

        assertSerialised(window.renderGate, () -> offlineFrame(shell),
                () -> shell.handle(KeyEvent.ofChar('x')), window.keyGate);
    }

    @Test
    void framesWaitForKeyRoutingThatIsInProgress() throws Exception {
        GatedToolWindow window = new GatedToolWindow();
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes()));

        assertSerialised(window.keyGate, () -> shell.handle(KeyEvent.ofChar('x')),
                () -> offlineFrame(shell), window.renderGate);
    }

    @Test
    void twoFramesAreNeverDrawnAtTheSameTime() throws Exception {
        GatedToolWindow window = new GatedToolWindow();
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes()));

        assertSerialised(window.renderGate, () -> offlineFrame(shell),
                () -> offlineFrame(shell), window.renderGate);
    }

    private static void assertSerialised(Gate firstGate, Runnable first, Runnable second, Gate secondGate)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            firstGate.park();
            Future<?> holder = pool.submit(first);
            assertTrue(firstGate.entered.await(5, TimeUnit.SECONDS), "the first call must reach the tool window");

            Future<?> waiter = pool.submit(second);
            assertThrows(TimeoutException.class, () -> waiter.get(300, TimeUnit.MILLISECONDS),
                    "the second call must wait for the first one to return");
            int entriesOfTheFirstCall = secondGate == firstGate ? 1 : 0;
            assertEquals(entriesOfTheFirstCall, secondGate.entries.get(),
                    "the second call must not reach the tool window while the first one is parked");

            firstGate.release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            waiter.get(5, TimeUnit.SECONDS);
        } finally {
            firstGate.release.countDown();
            pool.shutdownNow();
        }
    }

    private static ToolkitTestRunner runShell(VintelliShell shell) throws Exception {
        ToolkitTestRunner test = ToolkitTestRunner.runTest(shell::root, SIZE);
        test.runner().styleEngine(shell.themes().engine());
        test.runner().eventRouter().addGlobalHandler(shell);
        return test;
    }

    private static VintelliShell defaultShell() throws IOException {
        ShellThemes themes = themes();
        ToolWindowRegistry registry = new ToolWindowRegistry(List.of(
                new RunToolWindow(() -> themes), new TerminalToolWindow(() -> themes),
                new ProblemsToolWindow(() -> themes)));
        return new VintelliShell(ShellConfig.of(registry.toolWindows(), new ShellState(), themes));
    }

    static ShellThemes themes() {
        return new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
    }

    private static Buffer offlineFrame(VintelliShell shell) {
        Buffer buffer = Buffer.empty(VIEWPORT);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(shell.themes().engine());
        shell.root().render(Frame.forTesting(buffer), VIEWPORT, context);
        return buffer;
    }

    private static String rowText(Buffer buffer, int row) {
        StringBuilder text = new StringBuilder();
        for (int x = 0; x < buffer.width(); x++) {
            text.append(buffer.get(x, row).symbol());
        }
        return text.toString();
    }

    private static String bufferText(Buffer buffer) {
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < buffer.height(); row++) {
            text.append(rowText(buffer, row)).append('\n');
        }
        return text.toString();
    }

    private static void press(Pilot pilot, char key) {
        pilot.press(key);
        pilot.pause(EVENT_WINDOW);
    }

    /**
     * Counts the calls that reach the tool window and, once parked, holds the
     * first of them until released, so a test controls how long the shell is
     * inside a render or a key routing step.
     */
    private static final class Gate {

        final AtomicInteger entries = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean parked;

        void park() {
            parked = true;
        }

        void pass() {
            entries.incrementAndGet();
            if (!parked) {
                return;
            }
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class GatedToolWindow implements ToolWindow {

        final Gate renderGate = new Gate();
        final Gate keyGate = new Gate();

        @Override
        public String id() {
            return "gated";
        }

        @Override
        public String title() {
            return "Gated";
        }

        @Override
        public char shortcut() {
            return '1';
        }

        @Override
        public int ordinal() {
            return 0;
        }

        @Override
        public void render(Frame frame, Rect area) {
            renderGate.pass();
        }

        @Override
        public boolean handleKey(KeyEvent event) {
            keyGate.pass();
            return true;
        }
    }
}
