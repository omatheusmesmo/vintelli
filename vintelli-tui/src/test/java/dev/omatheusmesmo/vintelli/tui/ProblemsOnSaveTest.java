package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Severity;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProblemsOnSaveTest {

    @TempDir
    Path project;

    private final ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);

    @Test
    void savingSendsTheFileToTheProviderAndItsPublicationsUpdateTheWindowAndTheEditor() throws Exception {
        Path file = Files.writeString(project.resolve("Broken.java"), "class Broken {}");
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new EditorBridge.OpenRequest(file, 0));
        PublishingDiagnostics provider = new PublishingDiagnostics();
        ProblemsToolWindow window = new ProblemsToolWindow(new ProblemsToolWindowTest.TestRegistry(provider), editor,
                () -> themes);
        AtomicInteger wakes = new AtomicInteger();
        window.setDeliver(update -> wakes.incrementAndGet());
        window.refreshInBackground();
        await(() -> wakes.get() == 1);

        editor.save();
        await(() -> provider.saved.size() == 1);
        assertEquals(file.toRealPath(), provider.saved.getFirst().toRealPath());

        provider.publish(file, List.of(error(file, "cannot convert")));
        await(() -> window.problems().size() == 1 && editor.diagnostics().size() == 1 && wakes.get() == 2);

        editor.save();
        await(() -> provider.saved.size() == 2);
        provider.publish(file, List.of());
        await(() -> window.problems().isEmpty() && editor.diagnostics().isEmpty() && wakes.get() == 3);
        window.close();
    }

    @Test
    void aPublicationForAFileWithoutATabReadsNothing() throws Exception {
        Path file = Files.writeString(project.resolve("Open.java"), "class Open {}");
        Path closed = Files.writeString(project.resolve("Closed.java"), "class Closed {}");
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new EditorBridge.OpenRequest(file, 0));
        PublishingDiagnostics provider = new PublishingDiagnostics();
        ProblemsToolWindow window = new ProblemsToolWindow(new ProblemsToolWindowTest.TestRegistry(provider), editor,
                () -> themes);
        AtomicInteger wakes = new AtomicInteger();
        window.setDeliver(update -> wakes.incrementAndGet());
        window.refreshInBackground();
        await(() -> wakes.get() == 1);

        provider.publish(closed, List.of(error(closed, "elsewhere")));
        provider.publish(file, List.of(error(file, "here")));
        await(() -> window.problems().size() == 1);

        int reads = provider.reads.get();
        provider.publish(closed, List.of());
        window.refreshInBackground();
        await(() -> provider.reads.get() == reads + 1);
        assertEquals(reads + 1, provider.reads.get());
        window.close();
    }

    private static Diagnostic error(Path file, String message) {
        return new Diagnostic(file, 0, 0, 0, 5, Severity.ERROR, "jdtls", message);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(condition.getAsBoolean());
    }

    private static final class PublishingDiagnostics implements DiagnosticsCapability {
        private final List<Path> saved = new CopyOnWriteArrayList<>();
        private final List<Consumer<Path>> listeners = new CopyOnWriteArrayList<>();
        private final Map<String, List<Diagnostic>> known = new ConcurrentHashMap<>();
        private final AtomicInteger reads = new AtomicInteger();

        void publish(Path file, List<Diagnostic> problems) throws IOException {
            known.put(file.getFileName().toString(), problems);
            Path published = file.toRealPath();
            listeners.forEach(listener -> listener.accept(published));
        }

        @Override public String identifier() { return "jdtls"; }
        @Override public String provenance() { return "jdtls over stdio"; }
        @Override public ProviderHealth health() { return ProviderHealth.available(); }
        @Override public void documentSaved(Path file) { saved.add(file); }
        @Override public void onPublication(Consumer<Path> listener) { listeners.add(listener); }

        @Override
        public CapabilityResult<List<Diagnostic>> diagnostics(Path file) {
            reads.incrementAndGet();
            return CapabilityResult.ok(known.getOrDefault(file.getFileName().toString(), List.of()));
        }
    }
}
