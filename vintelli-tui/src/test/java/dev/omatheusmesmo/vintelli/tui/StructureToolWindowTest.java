package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.Test;

class StructureToolWindowTest {

    private static final Rect AREA = Rect.of(40, 10);

    @Test
    void aSlowProviderNeverHoldsTheFrameAndTheOutlineArrivesOnTheRenderThread() throws Exception {
        FakeNavigation provider = new FakeNavigation(true);
        BlockingQueue<Runnable> renderThreadWork = new LinkedBlockingQueue<>();
        StructureToolWindow window = new StructureToolWindow(List.of(provider), themes());
        window.setDeliver(renderThreadWork::add);
        Buffer loading = Buffer.empty(AREA);

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            window.setActiveFile("Main.java");
            window.render(Frame.forTesting(loading), AREA);
        });

        assertTrue(provider.entered.await(5, TimeUnit.SECONDS), "the outline is asked off the render thread");
        assertTrue(text(loading).contains("Loading symbols"), text(loading));

        provider.release.countDown();
        Runnable update = renderThreadWork.poll(5, TimeUnit.SECONDS);
        assertNotNull(update, "the outline reaches the render thread");
        update.run();

        Buffer filled = Buffer.empty(AREA);
        window.render(Frame.forTesting(filled), AREA);
        assertTrue(text(filled).contains("Main"), text(filled));
        assertEquals(List.of("Main"), names(window));
    }

    @Test
    void aLateOutlineOfASupersededFileIsDropped() throws Exception {
        FakeNavigation provider = new FakeNavigation(true);
        BlockingQueue<Runnable> renderThreadWork = new LinkedBlockingQueue<>();
        StructureToolWindow window = new StructureToolWindow(List.of(provider), themes());
        window.setDeliver(renderThreadWork::add);

        window.setActiveFile("Main.java");
        assertTrue(provider.entered.await(5, TimeUnit.SECONDS));
        window.setActiveFile("Other.java");
        Runnable current = renderThreadWork.poll(5, TimeUnit.SECONDS);
        assertNotNull(current, "the outline of the current file reaches the render thread");
        current.run();
        assertEquals(List.of("Other"), names(window));

        provider.release.countDown();
        Runnable late = renderThreadWork.poll(5, TimeUnit.SECONDS);
        assertNotNull(late, "the late outline of the first file reaches the render thread");
        late.run();

        assertEquals(List.of("Other"), names(window));
        Buffer frame = Buffer.empty(AREA);
        window.render(Frame.forTesting(frame), AREA);
        assertFalse(text(frame).contains("Loading symbols"), text(frame));
    }

    @Test
    void withoutAHandOffTheOutlineIsReadOnTheCallingThread() {
        StructureToolWindow window = new StructureToolWindow(List.of(new FakeNavigation(false)), themes());

        window.setActiveFile("Main.java");

        assertEquals(List.of("Main"), names(window));
    }

    @Test
    void anUnavailableProviderSaysSoWithoutAskingForSymbols() {
        FakeNavigation provider = new FakeNavigation(false);
        provider.unavailable("no language server");
        StructureToolWindow window = new StructureToolWindow(List.of(provider), themes());

        window.setActiveFile("Main.java");

        assertEquals(0, provider.asked.get());
        assertEquals("LSP unavailable: no language server", window.status());
        Buffer frame = Buffer.empty(AREA);
        window.render(Frame.forTesting(frame), AREA);
        assertTrue(text(frame).contains("LSP unavailable: no language server"), text(frame));
    }

    @Test
    void filteringKeepsTheEnclosingTypesAndSelectsTheMatch() {
        StructureToolWindow window = new StructureToolWindow(themes());
        DocumentSymbol twice = new DocumentSymbol("twice()", 6, 3, 0, 4, 0, 3, 4, 3, 9, List.of());
        DocumentSymbol inner = new DocumentSymbol("Inner", 5, 2, 0, 5, 0, 2, 6, 2, 11, List.of(twice));
        DocumentSymbol area = new DocumentSymbol("area()", 6, 1, 0, 1, 9, 1, 4, 1, 8, List.of());
        window.setSymbols(List.of(
                new DocumentSymbol("Circle", 5, 0, 0, 9, 0, 0, 6, 0, 12, List.of(area, inner))));

        for (char typed : "tw".toCharArray()) {
            window.handleKey(KeyEvent.ofChar(typed));
        }
        Buffer frame = Buffer.empty(AREA);
        window.render(Frame.forTesting(frame), AREA);

        assertTrue(text(frame).contains("  Circle"), text(frame));
        assertTrue(text(frame).contains("    Inner"), text(frame));
        assertTrue(text(frame).contains(">     twice()"), text(frame));
        assertFalse(text(frame).contains("area()"), text(frame));
        assertEquals(twice, window.selectedSymbol());
    }

    private static List<String> names(StructureToolWindow window) {
        return window.symbols().stream().map(NavigationCapability.DocumentSymbol::name).toList();
    }

    private static ShellThemes themes() {
        return new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
    }

    private static String text(Buffer buffer) {
        StringBuilder value = new StringBuilder();
        for (int y = 0; y < buffer.area().height(); y++) {
            for (int x = 0; x < buffer.area().width(); x++) {
                value.append(buffer.get(x, y).symbol());
            }
            value.append('\n');
        }
        return value.toString();
    }

    private static final class FakeNavigation implements NavigationCapability {

        private final boolean blocks;
        private final AtomicBoolean first = new AtomicBoolean(true);
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger asked = new AtomicInteger();
        private ProviderHealth health = ProviderHealth.available();

        private FakeNavigation(boolean blocks) {
            this.blocks = blocks;
        }

        private void unavailable(String reason) {
            health = ProviderHealth.unavailable(reason);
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
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
            asked.incrementAndGet();
            if (blocks && first.compareAndSet(true, false)) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        return CapabilityResult.failed(
                                new CapabilityFailure("timeout", "the language server did not answer"));
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return CapabilityResult.failed(
                            new CapabilityFailure("dropped", "the outline request was interrupted"));
                }
            }
            String name = file.getFileName().toString().replace(".java", "");
            return CapabilityResult.ok(List.of(
                    new DocumentSymbol(name, 5, 0, 0, 9, 0, 0, 6, 0, 6 + name.length(), List.of())));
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
            return health;
        }

        @Override
        public String provenance() {
            return "test";
        }
    }
}
