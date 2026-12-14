package dev.omatheusmesmo.vintelli.tui.editor;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;

/**
 * Supplies the symbols that the sticky block pins above the viewport. Each new text of the open file asks the
 * navigation provider once the buffer has rested for the debounce time, on a virtual thread, and the answer reaches
 * the render thread through {@code deliver}. Nothing is pinned until an answer for the file arrives, and an answer
 * for an older text is dropped. A failed request keeps the symbols of the same file and is retried after a backoff,
 * so a provider that is down is not asked on every frame. {@link StickyScopes} checks every pinned name against the
 * buffer, so symbols that still describe an older text cannot pin the wrong line.
 */
public final class StickyScopeController {

    static final Duration DEBOUNCE = Duration.ofMillis(300);
    static final Duration RETRY_BACKOFF = Duration.ofSeconds(2);

    private final Supplier<NavigationCapability> navigation;
    private final BuiltinEditor editor;
    private final Consumer<Runnable> deliver;
    private final Duration debounce;
    private final LongSupplier clock;
    private final AtomicLong ticket = new AtomicLong();
    private Source observed;
    private boolean failed;
    private long retryAfter;
    private Path symbolsFile;
    private List<DocumentSymbol> symbols = List.of();

    /**
     * @param navigation the provider that serves document symbols, or null while none is available
     * @param deliver hands an update to the render thread, which applies it on its next pass
     */
    public StickyScopeController(Supplier<NavigationCapability> navigation, BuiltinEditor editor,
            Consumer<Runnable> deliver) {
        this(navigation, editor, deliver, DEBOUNCE, System::nanoTime);
    }

    StickyScopeController(Supplier<NavigationCapability> navigation, BuiltinEditor editor, Consumer<Runnable> deliver,
            Duration debounce, LongSupplier clock) {
        this.navigation = navigation;
        this.editor = editor;
        this.deliver = deliver;
        this.debounce = debounce;
        this.clock = clock;
    }

    /**
     * Reports the document the editor draws this frame. A text that differs from the one last reported asks the
     * provider again after the debounce time; the symbols of the previous text stay in place until then. An unchanged
     * text asks again only once a failed request has waited out the backoff.
     */
    void observe(EditorDocument document) {
        synchronized (editor) {
            Source now = new Source(document.file(), document.text());
            if (now.equals(observed) && (!failed || clock.getAsLong() - retryAfter < 0)) {
                return;
            }
            observed = now;
            failed = false;
            schedule(ticket.incrementAndGet(), now.file());
        }
    }

    /**
     * The headers to pin above the document row at the top of the viewport, outermost first, at most {@code limit}.
     */
    List<DocumentSymbol> pinned(EditorDocument document, int topRow, int limit) {
        if (!document.file().equals(symbolsFile)) {
            return List.of();
        }
        return StickyScopes.pinned(symbols, topRow, limit, document::documentLine);
    }

    private void schedule(long issued, Path file) {
        Thread.ofVirtual().name("vintelli-sticky-scopes").start(() -> {
            try {
                Thread.sleep(debounce);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (ticket.get() != issued) {
                return;
            }
            CapabilityResult<List<DocumentSymbol>> result = fetch(file);
            deliver.accept(() -> receive(issued, result));
        });
    }

    private CapabilityResult<List<DocumentSymbol>> fetch(Path file) {
        try {
            NavigationCapability provider = navigation.get();
            if (provider == null) {
                return CapabilityResult.failed(new CapabilityFailure("unavailable", "no navigation provider"));
            }
            return provider.documentSymbols(file);
        } catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            return CapabilityResult.failed(new CapabilityFailure("failed", reason));
        }
    }

    private void receive(long issued, CapabilityResult<List<DocumentSymbol>> result) {
        synchronized (editor) {
            if (ticket.get() != issued) {
                return;
            }
            Path file = observed.file();
            if (result instanceof CapabilityResult.Ok<List<DocumentSymbol>> ok) {
                symbols = ok.value();
                symbolsFile = file;
                failed = false;
                requestRevealOf(file);
            } else {
                failed = true;
                retryAfter = clock.getAsLong() + RETRY_BACKOFF.toNanos();
                if (!file.equals(symbolsFile)) {
                    symbols = List.of();
                    symbolsFile = null;
                }
            }
        }
    }

    private void requestRevealOf(Path file) {
        EditorDocument document = editor.document();
        if (document != null && document.file().equals(file)) {
            document.requestReveal();
        }
    }

    private record Source(Path file, String text) {
    }
}
