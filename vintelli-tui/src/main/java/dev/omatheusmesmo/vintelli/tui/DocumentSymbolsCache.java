package dev.omatheusmesmo.vintelli.tui;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;

/**
 * The last published document symbols of each file, read by the breadcrumb bar on every frame. A request asks the
 * provider on a virtual thread, so a language server that starts, syncs or answers slowly never holds the render
 * thread. The answer returns through the render-thread hand-off, and it is published only while its request is the
 * newest one of its file; a late answer of a superseded or forgotten request is dropped.
 */
final class DocumentSymbolsCache {

    private final Object lock = new Object();
    private final Map<Path, Entry> entries = new HashMap<>();
    private long lastRequest;

    void request(Path file, NavigationCapability provider, Consumer<Runnable> deliverToRenderThread) {
        synchronized (lock) {
            start(file, provider, deliverToRenderThread);
        }
    }

    void requestIfAbsent(Path file, NavigationCapability provider, Consumer<Runnable> deliverToRenderThread) {
        synchronized (lock) {
            if (!entries.containsKey(file)) {
                start(file, provider, deliverToRenderThread);
            }
        }
    }

    List<DocumentSymbol> published(Path file) {
        synchronized (lock) {
            Entry entry = entries.get(file);
            return entry == null ? List.of() : entry.published;
        }
    }

    void retain(Set<Path> openFiles) {
        synchronized (lock) {
            entries.keySet().retainAll(openFiles);
        }
    }

    private void start(Path file, NavigationCapability provider, Consumer<Runnable> deliverToRenderThread) {
        long request = ++lastRequest;
        Entry entry = entries.computeIfAbsent(file, key -> new Entry());
        entry.latest = request;
        if (provider == null) {
            entry.published = List.of();
            return;
        }
        Thread.ofVirtual().name("vintelli-document-symbols-" + file.getFileName()).start(
                () -> load(file, request, provider, deliverToRenderThread));
    }

    private void load(Path file, long request, NavigationCapability provider,
            Consumer<Runnable> deliverToRenderThread) {
        List<DocumentSymbol> symbols = fetch(file, provider);
        deliverToRenderThread.accept(() -> publish(file, request, symbols));
    }

    private void publish(Path file, long request, List<DocumentSymbol> symbols) {
        synchronized (lock) {
            Entry entry = entries.get(file);
            if (entry != null && entry.latest == request) {
                entry.published = symbols;
            }
        }
    }

    private static List<DocumentSymbol> fetch(Path file, NavigationCapability provider) {
        try {
            CapabilityResult<List<DocumentSymbol>> result = provider.documentSymbols(file);
            return result instanceof CapabilityResult.Ok<List<DocumentSymbol>> ok ? ok.value() : List.of();
        } catch (RuntimeException unavailable) {
            return List.of();
        }
    }

    private static final class Entry {

        private long latest;
        private List<DocumentSymbol> published = List.of();
    }
}
