package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability.FoldRange;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Asks the folding provider for the regions of the open file once its text has rested for the debounce time, on a
 * virtual thread, and hands the answer to the render thread. Until it arrives, and when there is no provider or it
 * fails, the editor folds what it finds in the text on its own.
 */
public final class FoldingController {

    static final Duration DEBOUNCE = Duration.ofMillis(300);

    private final Supplier<FoldingCapability> folding;
    private final BuiltinEditor editor;
    private final Consumer<Runnable> deliver;
    private final Duration debounce;
    private final AtomicLong ticket = new AtomicLong();
    private EditorDocument observed;
    private long observedVersion;

    /**
     * @param folding the provider that serves folding ranges, or null while none is available
     * @param deliver hands an update to the render thread, which applies it on its next pass
     */
    public FoldingController(Supplier<FoldingCapability> folding, BuiltinEditor editor, Consumer<Runnable> deliver) {
        this(folding, editor, deliver, DEBOUNCE);
    }

    FoldingController(Supplier<FoldingCapability> folding, BuiltinEditor editor, Consumer<Runnable> deliver,
            Duration debounce) {
        this.folding = folding;
        this.editor = editor;
        this.deliver = deliver;
        this.debounce = debounce;
    }

    void observe(EditorDocument document) {
        synchronized (editor) {
            if (document == observed && document.version() == observedVersion) {
                return;
            }
            FoldingCapability provider = folding.get();
            if (provider == null) {
                return;
            }
            observed = document;
            observedVersion = document.version();
            schedule(provider, ticket.incrementAndGet(), document, observedVersion, document.file(), document.text());
        }
    }

    private void schedule(FoldingCapability provider, long issued, EditorDocument document, long version, Path file,
            String text) {
        Thread.ofVirtual().name("vintelli-folding").start(() -> {
            try {
                Thread.sleep(debounce);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (ticket.get() != issued) {
                return;
            }
            CapabilityResult<List<FoldRange>> result;
            try {
                result = provider.foldingRanges(file, text);
            } catch (RuntimeException failure) {
                return;
            }
            if (result instanceof CapabilityResult.Ok<List<FoldRange>> ok) {
                deliver.accept(() -> {
                    synchronized (editor) {
                        document.serverFolds(ok.value(), version);
                    }
                });
            }
        });
    }
}
