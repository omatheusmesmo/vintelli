package dev.omatheusmesmo.vintelli.lsp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.CompletionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.lsp4j.FoldingRangeKind;
import org.eclipse.lsp4j.CallHierarchyIncomingCall;
import org.eclipse.lsp4j.CallHierarchyItem;
import org.eclipse.lsp4j.CallHierarchyOutgoingCall;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.SymbolKind;
import org.eclipse.lsp4j.WorkspaceSymbol;
import org.eclipse.lsp4j.WorkspaceSymbolLocation;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.InsertReplaceEdit;
import org.eclipse.lsp4j.InsertTextFormat;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.TypeHierarchyItem;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DocumentHighlight;
import org.eclipse.lsp4j.DocumentHighlightKind;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DiagnosticTag;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior;
import org.eclipse.lsp4j.PrepareRenameResult;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MarkedString;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SelectionRange;
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.messages.Either3;
import org.jboss.logging.Logger;

/**
 * Generic client for a language server launched from a configured profile
 * (spike 23 resolution recorded in issue 20): the process is launched through
 * the LSP4J launcher with an executor that does not linger, the session runs
 * initialize, initialized, didOpen, didChange, didClose and shutdown/exit and
 * the capability ports of {@code vintelli-api} are served from it. Hover,
 * definition, references and completion are exposed for the surfaces that
 * consume the client directly.
 *
 * <p>Everything blocks: the SESSION lives on one process and the port contract
 * declares {@link CapabilityResult} instead of checked exceptions, so both an
 * offline server, a missing binary and a server that is still indexing end in
 * an explicit result the callers can render.
 */
@Singleton
public final class LspClient implements AutoCloseable, JavaDebugAdapterPort {

    private static final Logger LOG = Logger.getLogger(LspClient.class);

    private static final Duration DIAGNOSTICS_WAIT = Duration.ofSeconds(30);
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(60);
    private static final String START_DEBUG_SESSION_COMMAND = "vscode.java.startDebugSession";
    private static final int MAX_SELECTION_LEVELS = 256;
    private static final int MAX_SUPERTYPES = 32;

    private final LspProfileConfig profiles;
    private final LanguageServerDiscovery discovery;
    private final Duration commandTimeout;
    private final Object lock = new Object();
    private final List<Consumer<Path>> publicationListeners = new CopyOnWriteArrayList<>();
    private volatile LspServerSession session;
    private volatile Optional<String> runtimeFailure = Optional.empty();

    @Inject
    LspClient(LspProfileConfig profiles) {
        this(profiles, LanguageServerDiscovery.system(profiles.discoveryEnabled(),
                Path.of(System.getProperty("user.dir"))));
    }

    LspClient(LspProfileConfig profiles, Duration commandTimeout) {
        this(profiles, LanguageServerDiscovery.system(profiles.discoveryEnabled(),
                Path.of(System.getProperty("user.dir"))), commandTimeout);
    }

    LspClient(LspProfileConfig profiles, LanguageServerDiscovery discovery) {
        this(profiles, discovery, COMMAND_TIMEOUT);
    }

    LspClient(LspProfileConfig profiles, LanguageServerDiscovery discovery, Duration commandTimeout) {
        this.profiles = profiles;
        this.discovery = discovery;
        this.commandTimeout = commandTimeout;
        checkRuntime();
    }

    /**
     * @return the health of the configured profile: unavailable with a clear
     *         reason while no profile is selected, the command does not
     *         resolve or the last Java runtime check failed, available without
     *         starting the server
     */
    public ProviderHealth health() {
        Selection selection = selection();
        if (selection.failure() != null) {
            return ProviderHealth.unavailable(selection.failure());
        }
        LspServerSession current = session;
        if (current != null && !current.isLive()) {
            return ProviderHealth.unavailable("the language server of profile '" + current.profileName()
                    + "' is not running");
        }
        return ProviderHealth.available();
    }

    @Override
    public ProviderHealth debugAdapterHealth() {
        String configurationFailure = debugAdapterConfigurationFailure();
        if (!configurationFailure.isEmpty()) {
            return ProviderHealth.unavailable(configurationFailure);
        }
        LspServerSession current = session;
        if (current != null && current.isLive()
                && !current.supportsExecuteCommand(START_DEBUG_SESSION_COMMAND)) {
            return ProviderHealth.unavailable("the language server does not advertise "
                    + START_DEBUG_SESSION_COMMAND + "; verify that the Java debug bundle is installed and loaded");
        }
        return ProviderHealth.available();
    }

    @Override
    public CapabilityResult<Integer> startDebugAdapter() {
        String configurationFailure = debugAdapterConfigurationFailure();
        if (!configurationFailure.isEmpty()) {
            return debugAdapterUnavailable(configurationFailure);
        }
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return debugAdapterUnavailable(selection.failure());
        }
        if (configuredBundles(selection.settings().initializationOptions().orElse(null)).isEmpty()) {
            return debugAdapterUnavailable("the jdt.ls profile has no Java debug bundle in "
                    + "initializationOptions.bundles");
        }
        try {
            LspServerSession current = ensureStarted(selection);
            if (!current.supportsExecuteCommand(START_DEBUG_SESSION_COMMAND)) {
                return debugAdapterUnavailable("the language server does not advertise "
                        + START_DEBUG_SESSION_COMMAND);
            }
            Integer port = adapterPortOf(current.executeCommand(START_DEBUG_SESSION_COMMAND));
            if (port == null) {
                return debugAdapterUnavailable("the language server returned an invalid DAP adapter port");
            }
            return CapabilityResult.ok(port);
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return debugAdapterUnavailable(failureDetail(selection, failure).detail());
        }
    }

    /**
     * @return all problems the server pushed for the file; a failed result
     *         carries the configuration or readiness reason, including the
     *         still indexing state of a server that publishes nothing in time
     */
    public CapabilityResult<List<DiagnosticsCapability.Diagnostic>> diagnostics(Path file) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            String content = Files.readString(file);
            List<Diagnostic> problems = current.isOpen(file)
                    ? current.knownDiagnostics(file)
                    : current.publishAndAwait(file, () -> current.openDocument(file, content), DIAGNOSTICS_WAIT);
            return CapabilityResult.ok(problems.stream().map(problem -> capabilityDiagnostic(file, problem)).toList());
        } catch (TimeoutException notTranslated) {
            return CapabilityResult.failed(new CapabilityFailure("not-ready",
                    "the language server of profile '" + selection.profile() + "' published no diagnostics for '"
                            + file + "' within " + DIAGNOSTICS_WAIT.toSeconds() + "s; it may still be indexing"));
        } catch (IOException | InterruptedException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * @return the hover at the file position as markdown, empty when the
     *         server has no hover there
     */
    public CapabilityResult<String> hover(Path file, int line, int column) {
        return serve(requestSelection(),
                current -> current.hover(LspServerSession.uriFor(file), new Position(line, column)),
                LspClient::hoverText);
    }

    /**
     * Asks for the hover at the position after the session has received {@code content} as the text of the
     * document, so the documentation sees unsaved edits. The change notification is sent without waiting for the
     * diagnostics it triggers, so a documentation request never waits on them.
     *
     * @return the hover as markdown, empty when the server has no hover there
     */
    public CapabilityResult<String> hover(Path file, String content, int line, int column) {
        return serve(requestSelection(), current -> {
            current.synchronizeDocument(file, content);
            return current.hover(LspServerSession.uriFor(file), new Position(line, column));
        }, LspClient::hoverText);
    }

    /**
     * @return the problems the server publishes after the change notification
     */
    public CapabilityResult<List<DiagnosticsCapability.Diagnostic>> modifyDocument(Path file, String content) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            String disk = Files.readString(file);
            if (!current.isOpen(file)) {
                current.publishAndAwait(file, () -> current.openDocument(file, disk), DIAGNOSTICS_WAIT);
            }
            List<Diagnostic> problems = current.publishAndAwait(file,
                    () -> current.changeDocument(file, content), DIAGNOSTICS_WAIT);
            return CapabilityResult.ok(problems.stream().map(problem -> capabilityDiagnostic(file, problem)).toList());
        } catch (TimeoutException notYetPublishing) {
            return CapabilityResult.failed(new CapabilityFailure("not-ready",
                    "the language server of profile '" + selection.profile() + "' published no diagnostics for '"
                            + file + "' within " + DIAGNOSTICS_WAIT.toSeconds() + "s; it may still be indexing"));
        } catch (IOException | InterruptedException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * Sends the saved text of the file to a running server, followed by the save notification its sync options ask
     * for. A save during the start of the server waits for it; a save never starts one.
     */
    public void documentSaved(Path file) {
        LspServerSession current;
        synchronized (lock) {
            current = session;
        }
        if (current == null || !current.isLive()) {
            return;
        }
        try {
            current.saveDocument(file, Files.readString(file));
        } catch (IOException | RuntimeException failure) {
            LOG.debug("the didSave notification for '" + file + "': " + LspServerSession.failureDetail(failure),
                    failure);
        }
    }

    /**
     * @param listener told the file of every diagnostics publication of the running and later sessions
     */
    public void onDiagnosticsPublished(Consumer<Path> listener) {
        publicationListeners.add(listener);
    }

    private void published(String uri) {
        fileOf(uri).ifPresent(file -> publicationListeners.forEach(listener -> listener.accept(file)));
    }

    /**
     * Tells the server the document truth went back to the file on disk.
     */
    public void closeDocument(Path file) {
        LspServerSession current = session;
        if (current == null || !current.isLive()) {
            return;
        }
        try {
            current.closeDocument(file);
        } catch (RuntimeException failure) {
            LOG.debug("the didClose notification for '" + file + "': " + LspServerSession.failureDetail(failure),
                    failure);
        }
    }

    /**
     * @return the definitions of the symbol at the file position
     */
    public CapabilityResult<List<CodeReference>> definition(Path file, int line, int column) {
        return serve(requestSelection(),
                current -> current.definition(LspServerSession.uriFor(file), new Position(line, column)),
                LspClient::definitionTargets);
    }

    /**
     * @return the declarations that implement or override the symbol at the file position
     */
    public CapabilityResult<List<CodeReference>> implementations(Path file, int line, int column) {
        return serve(requestSelection(),
                current -> current.implementation(LspServerSession.uriFor(file), new Position(line, column)),
                LspClient::definitionTargets);
    }

    /**
     * @return the direct supertypes of the type declared at the file position, without {@code java.lang.Object}
     */
    public CapabilityResult<List<CodeReference>> superTypes(Path file, int line, int column) {
        return serve(requestSelection(), current -> {
            List<TypeHierarchyItem> items = current.prepareTypeHierarchy(LspServerSession.uriFor(file),
                    new Position(line, column));
            if (items == null || items.isEmpty()) {
                return List.<TypeHierarchyItem>of();
            }
            return supertypesOf(current, items.get(0));
        }, items -> items.stream()
                .filter(item -> !("Object".equals(item.getName()) && "java.lang".equals(item.getDetail())))
                .map(item -> referenceOf(new Location(item.getUri(), item.getSelectionRange())))
                .toList());
    }

    /**
     * Walks the supertypes of the type declared at the file position, closest first, and stops on each path at the
     * first type whose outline declares a method with the signature. At most {@value #MAX_SUPERTYPES} types are
     * read.
     *
     * @return the declarations of the overridden or implemented method
     */
    public CapabilityResult<List<CodeReference>> superMethods(Path file, int line, int column,
            NavigationCapability.MethodSignature method) {
        return serve(requestSelection(), current -> {
            List<TypeHierarchyItem> items = current.prepareTypeHierarchy(LspServerSession.uriFor(file),
                    new Position(line, column));
            if (items == null || items.isEmpty()) {
                return List.<CodeReference>of();
            }
            Deque<TypeHierarchyItem> pending = new ArrayDeque<>(supertypesOf(current, items.get(0)));
            Set<String> visited = new HashSet<>();
            List<CodeReference> found = new ArrayList<>();
            while (!pending.isEmpty() && visited.size() < MAX_SUPERTYPES) {
                TypeHierarchyItem type = pending.poll();
                if (!visited.add(type.getUri() + "#" + type.getName())) {
                    continue;
                }
                Optional<DocumentSymbol> declared = methodOf(
                        documentSymbolsOf(current.documentSymbol(type.getUri())), type, method);
                if (declared.isPresent()) {
                    DocumentSymbol symbol = declared.get();
                    found.add(new CodeReference(LspServerSession.fileFor(type.getUri()), symbol.selectionStartLine(),
                            symbol.selectionStartColumn(), symbol.selectionEndLine(), symbol.selectionEndColumn()));
                } else {
                    pending.addAll(supertypesOf(current, type));
                }
            }
            return List.copyOf(found);
        }, Function.identity());
    }

    /**
     * @return the source jdt.ls gives for a {@code jdt://} class URI, a failed result when there is none
     */
    public CapabilityResult<String> classFileContents(String uri) {
        CapabilityResult<String> source = serve(requestSelection(), current -> current.classFileContents(uri),
                Function.identity());
        if (source instanceof CapabilityResult.Ok<String> ok && ok.value().isBlank()) {
            return CapabilityResult.failed(new CapabilityFailure("no source",
                    "the language server returned no text for " + uri));
        }
        return source;
    }

    /**
     * @return the project wide references of the symbol at the file position
     */
    public CapabilityResult<List<CodeReference>> references(Path file, int line, int column,
            boolean includeDeclaration) {
        return serve(requestSelection(),
                current -> current.references(LspServerSession.uriFor(file), new Position(line, column),
                        includeDeclaration),
                LspClient::referenceTargets);
    }

    /**
     * @return the occurrences of the symbol at the file position inside that file; a failed result with reason
     *         {@code not-advertised} when the server does not advertise {@code documentHighlightProvider}, without
     *         sending the request
     */
    public CapabilityResult<List<DocumentHighlightEntry>> documentHighlights(Path file, int line, int column) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            if (!current.documentHighlightAdvertised()) {
                return CapabilityResult.failed(new CapabilityFailure("not-advertised",
                        "the language server of profile '" + selection.profile()
                                + "' does not advertise documentHighlightProvider"));
            }
            return CapabilityResult.ok(current.documentHighlight(LspServerSession.uriFor(file),
                    new Position(line, column)).stream().map(LspClient::highlightOf).toList());
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * @return the ranges that enclose the file position, innermost first, each one enclosing the previous; a failed
     *         result with reason {@code not-advertised} when the server does not advertise
     *         {@code selectionRangeProvider}, without sending the request
     */
    public CapabilityResult<List<SelectionRangeEntry>> selectionRanges(Path file, int line, int column) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            if (!current.selectionRangeAdvertised()) {
                return CapabilityResult.failed(new CapabilityFailure("not-advertised",
                        "the language server of profile '" + selection.profile()
                                + "' does not advertise selectionRangeProvider"));
            }
            return CapabilityResult.ok(enclosingRanges(current.selectionRange(LspServerSession.uriFor(file),
                    new Position(line, column))));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * @return the foldable regions of the file for the text {@code content}; a failed result with reason
     *         {@code not-advertised} when the server does not advertise {@code foldingRangeProvider}, without
     *         sending the request
     */
    public CapabilityResult<List<FoldingCapability.FoldRange>> foldingRanges(Path file, String content) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            if (!current.foldingRangeAdvertised()) {
                return CapabilityResult.failed(new CapabilityFailure("not-advertised",
                        "the language server of profile '" + selection.profile()
                                + "' does not advertise foldingRangeProvider"));
            }
            current.synchronizeDocument(file, content);
            return CapabilityResult.ok(current.foldingRange(LspServerSession.uriFor(file)).stream()
                    .map(range -> new FoldingCapability.FoldRange(range.getStartLine(), range.getEndLine(),
                            foldKind(range.getKind())))
                    .toList());
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    private static FoldingCapability.Kind foldKind(String kind) {
        if (FoldingRangeKind.Comment.equals(kind)) {
            return FoldingCapability.Kind.COMMENT;
        }
        return FoldingRangeKind.Imports.equals(kind) ? FoldingCapability.Kind.IMPORTS : FoldingCapability.Kind.REGION;
    }

    /**
     * @return the completions at the file position for the text the server already holds; the client neither
     *         reads the file nor opens or replaces the document
     */
    public CapabilityResult<List<CompletionEntry>> completion(Path file, int line, int column) {
        return serve(requestSelection(), current -> completionAnswer(current, file, line, column),
                LspClient::completionEntries);
    }

    /**
     * Asks for the completions at the position after the session has received {@code content} as the text of
     * the document, so the suggestions see unsaved edits. The change notification is sent without waiting for
     * the diagnostics it triggers, which can take longer than the completion answer is worth.
     *
     * @return the completions in the order the server ranks them
     */
    public CapabilityResult<List<CompletionEntry>> completion(Path file, String content, int line, int column) {
        return serve(requestSelection(), current -> {
            current.synchronizeDocument(file, content);
            return completionAnswer(current, file, line, column);
        }, LspClient::completionEntries);
    }

    /**
     * Sends {@code completionItem/resolve} for an item the latest completion answer of this session offered. The
     * resolve runs on the session that answered; without a live session the item cannot be resolved, and the
     * call does not start a new server, because the item belongs to the server that sent it.
     *
     * @param item the item as the server sent it
     * @param timeout how long the server may take before the request counts as failed
     * @return the additional edits of the item, empty when the server sends none
     */
    public CapabilityResult<List<CompletionCapability.Replacement>> resolveCompletion(CompletionItem item,
            Duration timeout) {
        LspServerSession current = session;
        if (current == null || !current.isLive()) {
            return CapabilityResult.failed(new CapabilityFailure("dropped",
                    "the language server ended before the suggestion could be resolved"));
        }
        try {
            CompletionItem resolved = current.resolveCompletion(item, timeout);
            return CapabilityResult.ok(additionalEditsOf(resolved.getAdditionalTextEdits()));
        } catch (TimeoutException late) {
            return CapabilityResult.failed(new CapabilityFailure("timeout", "the language server of profile '"
                    + current.profileName() + "' did not answer completionItem/resolve within "
                    + timeout.toMillis() + " ms"));
        } catch (ExecutionException | InterruptedException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(new CapabilityFailure("unavailable", "the language server of profile '"
                    + current.profileName() + "' refused completionItem/resolve: "
                    + LspServerSession.failureDetail(failure)));
        }
    }

    /**
     * @return the document outline (classes, methods, fields, ...) the server
     *         returns for the file; an empty list when the server has no
     *         symbols for it
     */
    public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            String content = Files.readString(file);
            if (!current.isOpen(file)) {
                current.openDocument(file, content);
            }
            List<Either<SymbolInformation, org.eclipse.lsp4j.DocumentSymbol>> result = current.documentSymbol(
                    LspServerSession.uriFor(file));
            return CapabilityResult.ok(documentSymbolsOf(result));
        } catch (IOException | InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * Alias for {@link #documentSymbols(Path)} matching the LSP request name.
     */
    public CapabilityResult<List<DocumentSymbol>> documentSymbol(Path file) {
        return documentSymbols(file);
    }

    /**
     * Alias for {@link #documentSymbols(Path)}.
     */
    public CapabilityResult<List<DocumentSymbol>> symbols(Path file) {
        return documentSymbols(file);
    }

    /**
     * @return the workspace symbols the server ranks for the query, the empty query included; a symbol whose
     *         location is not a file has no file
     */
    public CapabilityResult<List<WorkspaceSymbolEntry>> workspaceSymbols(String query) {
        return serve(requestSelection(), current -> current.workspaceSymbol(query), LspClient::workspaceSymbolsOf);
    }

    /**
     * @return the code actions the server offers for the range, the diagnostics
     *         overlapping it are handed over as context; a failed result with
     *         reason {@code malformed} when the server answers with a payload that
     *         breaks the protocol
     */
    public CapabilityResult<List<CodeActionCapability.CodeAction>> codeActions(Path file,
            CodeActionCapability.SourceRange range, List<DiagnosticsCapability.Diagnostic> diagnostics) {
        return codeActions(file, range, diagnostics, List.of());
    }

    /**
     * @param kinds the action kinds the server is asked for through {@code context.only}, an empty list asks
     *        for every kind
     * @return the same outcome as {@link #codeActions(Path, CodeActionCapability.SourceRange, List)}
     */
    public CapabilityResult<List<CodeActionCapability.CodeAction>> codeActions(Path file,
            CodeActionCapability.SourceRange range, List<DiagnosticsCapability.Diagnostic> diagnostics,
            List<String> kinds) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            if (!current.isOpen(file)) {
                current.openDocument(file, Files.readString(file));
            }
            return CapabilityResult.ok(LspCodeActionMapper.codeActionsOf(current.codeAction(
                    LspServerSession.uriFor(file), LspCodeActionMapper.rangeOf(range),
                    LspCodeActionMapper.lspDiagnosticsOf(diagnostics), kinds)));
        } catch (LspCodeActionMapper.MalformedPayload malformed) {
            return CapabilityResult.failed(new CapabilityFailure("malformed",
                    "the language server of profile '" + selection.profile() + "' sent a malformed code action: "
                            + malformed.getMessage()));
        } catch (IOException | InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * @return the edits that format the whole document as the server sees {@code content}, empty when the
     *         server has nothing to change
     */
    public CapabilityResult<List<CodeActionCapability.WorkspaceEdit.TextEdit>> formatDocument(Path file,
            String content, CodeActionCapability.FormattingOptions options) {
        return format(file, content, null, options);
    }

    /**
     * @return the edits that format the lines of the range as the server sees {@code content}, empty when the
     *         server has nothing to change inside it
     */
    public CapabilityResult<List<CodeActionCapability.WorkspaceEdit.TextEdit>> formatRange(Path file,
            String content, CodeActionCapability.SourceRange range, CodeActionCapability.FormattingOptions options) {
        return format(file, content, range, options);
    }

    /**
     * @return the source actions of the {@code source.organizeImports} kind for the document as the server sees
     *         {@code content}; empty when the server offers none
     */
    public CapabilityResult<List<CodeActionCapability.CodeAction>> organizeImports(Path file, String content) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            current.synchronizeDocument(file, content);
            return CapabilityResult.ok(LspCodeActionMapper.codeActionsOf(
                    current.organizeImports(LspServerSession.uriFor(file), wholeDocument(content))));
        } catch (LspCodeActionMapper.MalformedPayload malformed) {
            return CapabilityResult.failed(new CapabilityFailure("malformed",
                    "the language server of profile '" + selection.profile() + "' sent a malformed code action: "
                            + malformed.getMessage()));
        } catch (IOException | InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    private CapabilityResult<List<CodeActionCapability.WorkspaceEdit.TextEdit>> format(Path file, String content,
            CodeActionCapability.SourceRange range, CodeActionCapability.FormattingOptions options) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            if (!current.supportsFormatting(range != null)) {
                return CapabilityResult.failed(new CapabilityFailure("not-supported",
                        "the language server of profile '" + selection.profile() + "' does not advertise "
                                + (range == null ? "textDocument/formatting" : "textDocument/rangeFormatting")));
            }
            current.synchronizeDocument(file, content);
            String uri = LspServerSession.uriFor(file);
            List<? extends TextEdit> edits = range == null
                    ? current.formatting(uri, options.tabSize(), options.insertSpaces())
                    : current.rangeFormatting(uri, LspCodeActionMapper.rangeOf(range), options.tabSize(),
                            options.insertSpaces());
            return CapabilityResult.ok(LspCodeActionMapper.textEditsOf(edits));
        } catch (LspCodeActionMapper.MalformedPayload malformed) {
            return CapabilityResult.failed(new CapabilityFailure("malformed",
                    "the language server of profile '" + selection.profile() + "' sent a malformed text edit: "
                            + malformed.getMessage()));
        } catch (IOException | InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * The range that covers the whole text, which a source action request names.
     */
    private static Range wholeDocument(String content) {
        String[] lines = content.split("\n", -1);
        return new Range(new Position(0, 0), new Position(lines.length - 1, lines[lines.length - 1].length()));
    }

    /**
     * Asks whether the symbol at the position can be renamed, after the session has received {@code content} as the
     * text of the document, so the server sees unsaved edits.
     *
     * @return the name the server suggests, empty when it suggests none and the range alone is the target; a failed
     *         result with reason {@code not-resolvable} when the server rejects the position
     */
    public CapabilityResult<String> prepareRename(Path file, String content, int line, int column) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            current.synchronizeDocument(file, content);
            Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior> answer = current.prepareRename(
                    LspServerSession.uriFor(file), new Position(line, column));
            if (answer == null) {
                return notRenameable();
            }
            return CapabilityResult.ok(suggestedName(answer));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (rejectedByServer(failure)) {
                return notRenameable();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * Asks the server for the edits that rename the symbol at the position, after the session has received
     * {@code content} as the text of the document.
     *
     * @return the edits of the rename, which may span several files
     */
    public CapabilityResult<CodeActionCapability.WorkspaceEdit> rename(Path file, String content, int line, int column,
            String newName) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            current.synchronizeDocument(file, content);
            return CapabilityResult.ok(current.rename(LspServerSession.uriFor(file), new Position(line, column), newName));
        } catch (LspCodeActionMapper.MalformedPayload malformed) {
            return CapabilityResult.failed(new CapabilityFailure("malformed",
                    "the language server of profile '" + selection.profile() + "' sent a malformed rename: "
                            + malformed.getMessage()));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * Runs a command of a code action through {@code workspace/executeCommand}. The server may ask for
     * workspace edits while the command runs; each one goes to the sink, and the sink's decision is the
     * answer the server receives. A command the server does not advertise is refused before the request;
     * a request that is not answered within the command timeout fails as {@code timeout}, and a lost
     * connection as {@code dropped}, so the caller can tell them apart.
     *
     * @return the number of workspace edit requests received while the command ran
     */
    public CapabilityResult<Integer> executeCommand(CodeActionCapability.CommandRef command,
            CodeActionCapability.WorkspaceEditSink edits) {
        Selection selection = requestSelection();
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        LspServerSession current = null;
        try {
            current = ensureStarted(selection);
            if (!current.supportsExecuteCommand(command.identifier())) {
                return CapabilityResult.failed(new CapabilityFailure("not-advertised",
                        "the language server of profile '" + selection.profile() + "' does not advertise '"
                                + command.identifier() + "'"));
            }
            return CapabilityResult.ok(current.executeCommand(command.identifier(), command.arguments(), edits,
                    commandTimeout));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(commandFailure(selection, current, command.identifier(), failure));
        }
    }

    /**
     * @return call sites that call the symbol under the position
     */
    public CapabilityResult<List<CallHierarchyCapability.CallSite>> callers(
            CallHierarchyCapability.SourcePosition position) {
        return callSite(requestSelection(), position, false);
    }

    /**
     * @return call sites the symbol under the position calls
     */
    public CapabilityResult<List<CallHierarchyCapability.CallSite>> callees(
            CallHierarchyCapability.SourcePosition position) {
        return callSite(requestSelection(), position, true);
    }

    /**
     * @return the types the type under the position extends or implements
     */
    public CapabilityResult<List<TypeHierarchyCapability.TypeSite>> supertypes(
            TypeHierarchyCapability.SourcePosition position) {
        return typeSite(requestSelection(), position, false);
    }

    /**
     * @return the types that extend or implement the type under the position
     */
    public CapabilityResult<List<TypeHierarchyCapability.TypeSite>> subtypes(
            TypeHierarchyCapability.SourcePosition position) {
        return typeSite(requestSelection(), position, true);
    }

    /**
     * @return the name of the profile that serves, empty while none is selected
     */
    public Optional<String> activeProfileName() {
        Selection selection = selection();
        if (selection.profile() != null) {
            return Optional.of(selection.profile());
        }
        return Optional.empty();
    }

    /**
     * @return how the active server was picked: the configured profile, or the
     *         {@code jdtls} executable found on {@code PATH}, or a plain
     *         {@code lsp} label while no server is selected
     */
    public String activeProvenance() {
        Selection selection = selection();
        if (selection.profile() == null) {
            return "lsp over stdio";
        }
        return selection.discovered() ? "found on PATH over stdio" : selection.profile() + " over stdio";
    }

    @Override
    @PreDestroy
    public void close() {
        synchronized (lock) {
            LspServerSession current = session;
            session = null;
            if (current != null) {
                current.close();
            }
        }
    }

    private CapabilityResult<List<CallHierarchyCapability.CallSite>> callSite(Selection selection,
            CallHierarchyCapability.SourcePosition position, boolean outgoing) {
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            String uri = LspServerSession.uriFor(position.filePath());
            List<CallHierarchyItem> items = current.prepareCallHierarchy(uri, new Position(position.line(),
                    position.column()));
            if (items == null || items.isEmpty()) {
                return CapabilityResult.failed(new CapabilityFailure("not-resolvable",
                        "the position " + position.filePath() + ":" + position.line() + ":" + position.column()
                                + " does not resolve to a symbol"));
            }
            List<CallHierarchyCapability.CallSite> calls = new ArrayList<>();
            if (outgoing) {
                for (CallHierarchyOutgoingCall call : current.outgoingCalls(items.get(0))) {
                    if (!inLibrary(call.getTo().getUri())) {
                        calls.add(callSiteOf(call.getTo()));
                    }
                }
            } else {
                for (CallHierarchyIncomingCall call : current.incomingCalls(items.get(0))) {
                    if (!inLibrary(call.getFrom().getUri())) {
                        calls.add(callSiteOf(call.getFrom()));
                    }
                }
            }
            return CapabilityResult.ok(List.copyOf(calls));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    /**
     * Fetches the feature and wraps it into the typed outcome of the call,
     * including the failure of a session that cannot answer.
     */
    private <V, T> CapabilityResult<T> serve(Selection selection, SessionQuery<V> query,
            Function<V, T> mapping) {
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            return CapabilityResult.ok(mapping.apply(query.fetch(current)));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    @FunctionalInterface
    private interface SessionQuery<V> {
        V fetch(LspServerSession session) throws IOException, InterruptedException, ExecutionException, TimeoutException;
    }

    private CapabilityResult<List<TypeHierarchyCapability.TypeSite>> typeSite(Selection selection,
            TypeHierarchyCapability.SourcePosition position, boolean subtypes) {
        if (selection.failure() != null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", selection.failure()));
        }
        try {
            LspServerSession current = ensureStarted(selection);
            String uri = LspServerSession.uriFor(position.filePath());
            List<TypeHierarchyItem> items = current.prepareTypeHierarchy(uri, new Position(position.line(),
                    position.column()));
            if (items == null || items.isEmpty()) {
                return CapabilityResult.failed(new CapabilityFailure("not-resolvable",
                        "the position " + position.filePath() + ":" + position.line() + ":" + position.column()
                                + " does not resolve to a type"));
            }
            List<TypeHierarchyItem> related = subtypes ? current.subtypes(items.get(0))
                    : current.supertypes(items.get(0));
            List<TypeHierarchyCapability.TypeSite> types = new ArrayList<>();
            if (related != null) {
                for (TypeHierarchyItem item : related) {
                    if (!inLibrary(item.getUri())) {
                        types.add(typeSiteOf(item));
                    }
                }
            }
            return CapabilityResult.ok(List.copyOf(types));
        } catch (ExecutionException | IOException | InterruptedException | TimeoutException | RuntimeException failure) {
            if (failure instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return CapabilityResult.failed(failureDetail(selection, failure));
        }
    }

    private static List<TypeHierarchyItem> supertypesOf(LspServerSession current, TypeHierarchyItem item)
            throws ExecutionException, InterruptedException, TimeoutException {
        List<TypeHierarchyItem> found = current.supertypes(item);
        return found == null ? List.of() : found;
    }

    private static Optional<DocumentSymbol> methodOf(List<DocumentSymbol> outline, TypeHierarchyItem type,
            NavigationCapability.MethodSignature method) {
        return typeOf(outline, type).stream()
                .flatMap(owner -> owner.children().stream())
                .filter(child -> child.kind() == SymbolKind.Method
                        && NavigationCapability.MethodSignature.of(child.name()).equals(method))
                .findFirst();
    }

    private static Optional<DocumentSymbol> typeOf(List<DocumentSymbol> symbols, TypeHierarchyItem type) {
        int line = lineOf(type.getSelectionRange());
        String name = type.getName().replaceFirst("<.*", "");
        for (DocumentSymbol symbol : symbols) {
            boolean isType = symbol.kind() == SymbolKind.Class || symbol.kind() == SymbolKind.Interface
                    || symbol.kind() == SymbolKind.Enum || symbol.kind() == SymbolKind.Struct;
            if (isType && (symbol.selectionStartLine() == line
                    || symbol.name().replaceFirst("<.*", "").equals(name))) {
                return Optional.of(symbol);
            }
            Optional<DocumentSymbol> nested = typeOf(symbol.children(), type);
            if (nested.isPresent()) {
                return nested;
            }
        }
        return Optional.empty();
    }

    private static CapabilityFailure failureDetail(Selection selection, Throwable failure) {
        String detail = "the language server of profile '" + selection.profile() + "' refused the request: "
                + LspServerSession.failureDetail(failure);
        LOG.debug(detail, failure);
        return new CapabilityFailure("unavailable", detail);
    }

    private static CapabilityResult<String> notRenameable() {
        return CapabilityResult.failed(new CapabilityFailure("not-resolvable",
                "the position does not name a symbol that can be renamed"));
    }

    private static boolean rejectedByServer(Throwable failure) {
        return failure instanceof ExecutionException && failure.getCause() instanceof ResponseErrorException;
    }

    private static String suggestedName(Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior> answer) {
        if (answer.isSecond() && answer.getSecond().getPlaceholder() != null) {
            return answer.getSecond().getPlaceholder();
        }
        return "";
    }

    private CapabilityFailure commandFailure(Selection selection, LspServerSession session, String command,
            Throwable failure) {
        if (session != null && session.connectionLost()) {
            return new CapabilityFailure("dropped", "the connection to the language server of profile '"
                    + selection.profile() + "' dropped while it ran '" + command + "'");
        }
        if (failure instanceof TimeoutException) {
            return new CapabilityFailure("timeout", "the language server of profile '" + selection.profile()
                    + "' did not answer '" + command + "' within " + commandTimeout.toMillis() + " ms");
        }
        return failureDetail(selection, failure);
    }


    private static List<DocumentSymbol> documentSymbolsOf(
            List<Either<SymbolInformation, org.eclipse.lsp4j.DocumentSymbol>> result) {
        if (result == null) {
            return List.of();
        }
        List<DocumentSymbol> mapped = new ArrayList<>();
        for (Either<SymbolInformation, org.eclipse.lsp4j.DocumentSymbol> item : result) {
            if (item.isLeft()) {
                mapped.add(documentSymbolOf(item.getLeft()));
            } else if (item.getRight() != null) {
                mapped.add(documentSymbolOf(item.getRight()));
            }
        }
        return mapped;
    }

    private static List<WorkspaceSymbolEntry> workspaceSymbolsOf(
            Either<List<? extends SymbolInformation>, List<? extends WorkspaceSymbol>> result) {
        if (result == null) {
            return List.of();
        }
        List<WorkspaceSymbolEntry> mapped = new ArrayList<>();
        if (result.isLeft()) {
            for (SymbolInformation info : result.getLeft()) {
                Location location = info.getLocation();
                mapped.add(workspaceSymbolOf(info.getName(), info.getKind(), info.getContainerName(),
                        location == null ? null : location.getUri(), location == null ? null : location.getRange()));
            }
        } else {
            for (WorkspaceSymbol symbol : result.getRight()) {
                Either<Location, WorkspaceSymbolLocation> location = symbol.getLocation();
                mapped.add(location.isLeft()
                        ? workspaceSymbolOf(symbol.getName(), symbol.getKind(), symbol.getContainerName(),
                                location.getLeft().getUri(), location.getLeft().getRange())
                        : workspaceSymbolOf(symbol.getName(), symbol.getKind(), symbol.getContainerName(),
                                location.getRight().getUri(), null));
            }
        }
        mapped.sort(Comparator.comparing(entry -> entry.file().isEmpty()));
        return List.copyOf(mapped);
    }

    /** A class inside a jar or the JDK, which the hierarchy windows have no way to open. */
    private static boolean inLibrary(String uri) {
        return uri != null && uri.startsWith("jdt:");
    }

    private static WorkspaceSymbolEntry workspaceSymbolOf(String name, SymbolKind kind, String container, String uri,
            Range range) {
        return new WorkspaceSymbolEntry(name == null ? "" : name, kind == null ? 0 : kind.getValue(),
                container == null ? "" : container, fileOf(uri), lineOf(range), characterOf(range));
    }

    private static Optional<Path> fileOf(String uri) {
        if (uri == null || !uri.startsWith("file:")) {
            return Optional.empty();
        }
        try {
            return Optional.of(Path.of(LspServerSession.fileFor(uri)));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static DocumentSymbol documentSymbolOf(org.eclipse.lsp4j.DocumentSymbol symbol) {
        Range range = symbol.getRange();
        Range selection = symbol.getSelectionRange();
        List<DocumentSymbol> children = symbol.getChildren() == null ? List.of()
                : symbol.getChildren().stream().map(LspClient::documentSymbolOf).toList();
        return new DocumentSymbol(symbol.getName(), symbol.getDetail(), symbol.getKind(),
                lineOf(range), characterOf(range),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getLine(),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getCharacter(),
                lineOf(selection), characterOf(selection),
                selection == null || selection.getEnd() == null ? 0 : selection.getEnd().getLine(),
                selection == null || selection.getEnd() == null ? 0 : selection.getEnd().getCharacter(),
                children);
    }

    private static DocumentSymbol documentSymbolOf(SymbolInformation info) {
        Location location = info.getLocation();
        Range range = location == null ? null : location.getRange();
        return new DocumentSymbol(info.getName(), "", info.getKind(),
                lineOf(range), characterOf(range),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getLine(),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getCharacter(),
                lineOf(range), characterOf(range),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getLine(),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getCharacter(),
                List.of());
    }


    private static String hoverText(Hover hover) {
        if (hover == null || hover.getContents() == null) {
            return "";
        }
        Either<List<Either<String, MarkedString>>, MarkupContent> contents = hover.getContents();
        if (contents.isLeft()) {
            return contents.getLeft().stream()
                    .map(item -> item.map(data -> data, data -> data.getValue()))
                    .collect(Collectors.joining("\n"));
        }
        MarkupContent markup = contents.getRight();
        return markup.getValue() == null ? "" : markup.getValue();
    }

    private static List<CodeReference> definitionTargets(
            Either<List<? extends Location>, List<? extends LocationLink>> definition) {
        if (definition.isLeft()) {
            return definition.getLeft().stream().map(LspClient::referenceOf).toList();
        }
        return definition.getRight().stream()
                .map(link -> new CodeReference(LspServerSession.fileFor(link.getTargetUri()),
                        lineOf(link.getTargetSelectionRange()), characterOf(link.getTargetSelectionRange()),
                        link.getTargetSelectionRange() == null ? 0 : link.getTargetSelectionRange().getEnd().getLine(),
                        link.getTargetSelectionRange() == null ? 0
                                : link.getTargetSelectionRange().getEnd().getCharacter()))
                .toList();
    }

    private static List<CodeReference> referenceTargets(List<? extends Location> locations) {
        return locations.stream().map(LspClient::referenceOf).toList();
    }

    private static DocumentHighlightEntry highlightOf(DocumentHighlight highlight) {
        Range range = highlight.getRange();
        DocumentHighlightKind kind = highlight.getKind() == null ? DocumentHighlightKind.Text : highlight.getKind();
        return new DocumentHighlightEntry(lineOf(range), characterOf(range),
                range == null ? 0 : range.getEnd().getLine(),
                range == null ? 0 : range.getEnd().getCharacter(), kind.getValue());
    }

    private static List<SelectionRangeEntry> enclosingRanges(List<SelectionRange> chains) {
        if (chains == null || chains.isEmpty() || chains.get(0) == null) {
            return List.of();
        }
        List<SelectionRangeEntry> ranges = new ArrayList<>();
        for (SelectionRange level = chains.get(0); level != null && ranges.size() < MAX_SELECTION_LEVELS;
                level = level.getParent()) {
            Range range = level.getRange();
            if (range != null) {
                ranges.add(new SelectionRangeEntry(lineOf(range), characterOf(range), range.getEnd().getLine(),
                        range.getEnd().getCharacter()));
            }
        }
        return List.copyOf(ranges);
    }

    private static CodeReference referenceOf(Location location) {
        Range range = location.getRange();
        return new CodeReference(LspServerSession.fileFor(location.getUri()),
                lineOf(range), characterOf(range),
                range == null ? 0 : range.getEnd().getLine(),
                range == null ? 0 : range.getEnd().getCharacter());
    }

    private record CompletionAnswer(Either<List<CompletionItem>, CompletionList> items, boolean resolvable) {
    }

    private static CompletionAnswer completionAnswer(LspServerSession current, Path file, int line, int column)
            throws ExecutionException, InterruptedException, TimeoutException {
        return new CompletionAnswer(current.completion(LspServerSession.uriFor(file), new Position(line, column)),
                current.completionResolveAdvertised());
    }

    private static List<CompletionEntry> completionEntries(CompletionAnswer answer) {
        Either<List<CompletionItem>, CompletionList> completion = answer.items();
        List<CompletionItem> items = completion.isLeft() ? completion.getLeft() : completion.getRight().getItems();
        if (items == null) {
            return List.of();
        }
        return items.stream()
                .map(item -> completionEntryOf(item, answer.resolvable()))
                .sorted(Comparator.comparing(LspClient::completionSortKey))
                .toList();
    }

    private static String completionSortKey(CompletionEntry entry) {
        return entry.sortText() == null ? entry.label() : entry.sortText();
    }

    private static CompletionEntry completionEntryOf(CompletionItem item, boolean resolvable) {
        List<CompletionCapability.Replacement> additionalEdits = additionalEditsOf(item.getAdditionalTextEdits());
        return new CompletionEntry(item.getLabel(), completionKindOf(item.getKind()), item.getDetail(),
                completionReplacementOf(item.getTextEdit()), item.getInsertText(),
                InsertTextFormat.Snippet.equals(item.getInsertTextFormat()), item.getFilterText(),
                item.getSortText(), additionalEdits, resolvable && additionalEdits.isEmpty() ? item : null);
    }

    private static List<CompletionCapability.Replacement> additionalEditsOf(List<TextEdit> edits) {
        if (edits == null) {
            return List.of();
        }
        return edits.stream()
                .map(edit -> replacementOf(edit.getRange(), edit.getNewText()))
                .filter(Objects::nonNull)
                .toList();
    }

    private static CompletionCapability.Kind completionKindOf(CompletionItemKind kind) {
        if (kind == null) {
            return CompletionCapability.Kind.UNKNOWN;
        }
        try {
            return CompletionCapability.Kind.valueOf(kind.name()
                    .replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return CompletionCapability.Kind.UNKNOWN;
        }
    }

    private static CompletionCapability.Replacement completionReplacementOf(
            Either<TextEdit, InsertReplaceEdit> edit) {
        if (edit == null) {
            return null;
        }
        if (edit.isLeft()) {
            return replacementOf(edit.getLeft().getRange(), edit.getLeft().getNewText());
        }
        InsertReplaceEdit insertReplace = edit.getRight();
        return replacementOf(insertReplace.getInsert(), insertReplace.getNewText());
    }

    private static CompletionCapability.Replacement replacementOf(Range range, String newText) {
        if (range == null) {
            return null;
        }
        return new CompletionCapability.Replacement(range.getStart().getLine(), range.getStart().getCharacter(),
                range.getEnd().getLine(), range.getEnd().getCharacter(), newText);
    }

    private static TypeHierarchyCapability.TypeSite typeSiteOf(TypeHierarchyItem item) {
        Position start = item.getSelectionRange().getStart();
        return new TypeHierarchyCapability.TypeSite(item.getName(), item.getDetail(),
                new TypeHierarchyCapability.SourcePosition(
                        Path.of(LspServerSession.fileFor(item.getUri())),
                        start.getLine(), start.getCharacter()));
    }

    private static CallHierarchyCapability.CallSite callSiteOf(CallHierarchyItem item) {
        Position start = item.getSelectionRange().getStart();
        return new CallHierarchyCapability.CallSite(item.getName(), item.getDetail(),
                new CallHierarchyCapability.SourcePosition(
                        Path.of(LspServerSession.fileFor(item.getUri())),
                        start.getLine(), start.getCharacter()));
    }

    private static int lineOf(Range range) {
        return range == null || range.getStart() == null ? 0 : range.getStart().getLine();
    }

    private static int characterOf(Range range) {
        return range == null || range.getStart() == null ? 0 : range.getStart().getCharacter();
    }

    private static DiagnosticsCapability.Diagnostic capabilityDiagnostic(Path file, Diagnostic problem) {
        Range range = problem.getRange();
        String message = problem.getMessage() == null ? "" : problem.getMessage().map(
                body -> body,
                MarkupContent::getValue);
        return new DiagnosticsCapability.Diagnostic(file, lineOf(range), characterOf(range),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getLine(),
                range == null || range.getEnd() == null ? 0 : range.getEnd().getCharacter(),
                severityOf(problem.getSeverity()),
                problem.getSource() == null ? "" : problem.getSource(),
                message,
                isDeprecated(problem));
    }

    private static boolean isDeprecated(Diagnostic problem) {
        return problem.getTags() != null && problem.getTags().contains(DiagnosticTag.Deprecated);
    }

    private static DiagnosticsCapability.Severity severityOf(DiagnosticSeverity severity) {
        if (severity == null) {
            return DiagnosticsCapability.Severity.INFORMATION;
        }
        return switch (severity) {
            case Error -> DiagnosticsCapability.Severity.ERROR;
            case Warning -> DiagnosticsCapability.Severity.WARNING;
            case Hint -> DiagnosticsCapability.Severity.HINT;
            default -> DiagnosticsCapability.Severity.INFORMATION;
        };
    }

    private String debugAdapterConfigurationFailure() {
        Map<String, LspProfileConfig.Profile> configured = profiles.profiles();
        if (configured.isEmpty()) {
            return "Java debugging requires a configured jdt.ls profile";
        }
        String picked = profiles.profile().orElse(null);
        LspProfileConfig.Profile settings;
        if (picked != null) {
            settings = configured.get(picked);
            if (settings == null) {
                return "the selected language server profile '" + picked + "' is not configured";
            }
        } else if (configured.size() == 1) {
            settings = configured.values().iterator().next();
        } else {
            return "several language server profiles are configured; set vintelli.lsp.profile for Java debugging";
        }
        if (settings.command().orElse("").isBlank()) {
            return "the selected jdt.ls profile does not configure a command";
        }
        if (configuredBundles(settings.initializationOptions().orElse(null)).isEmpty()) {
            return "the selected jdt.ls profile must include the Java debug bundle in "
                    + "initializationOptions.bundles";
        }
        return "";
    }

    private static List<String> configuredBundles(String initializationOptions) {
        if (initializationOptions == null || initializationOptions.isBlank()) {
            return List.of();
        }
        try {
            JsonElement root = JsonParser.parseString(initializationOptions);
            if (!root.isJsonObject() || !root.getAsJsonObject().has("bundles")) {
                return List.of();
            }
            JsonElement bundles = root.getAsJsonObject().get("bundles");
            if (!bundles.isJsonArray()) {
                return List.of();
            }
            List<String> configured = new ArrayList<>();
            for (JsonElement bundle : bundles.getAsJsonArray()) {
                if (bundle.isJsonPrimitive() && bundle.getAsJsonPrimitive().isString()) {
                    String path = bundle.getAsString();
                    if (!path.isBlank()) {
                        configured.add(path);
                    }
                }
            }
            return List.copyOf(configured);
        } catch (RuntimeException malformed) {
            return List.of();
        }
    }

    private static Integer adapterPortOf(Object result) {
        if (result instanceof Number number) {
            return validPort(number.doubleValue());
        }
        if (result instanceof JsonElement json && json.isJsonPrimitive() && json.getAsJsonPrimitive().isNumber()) {
            return validPort(json.getAsDouble());
        }
        return null;
    }

    private static Integer validPort(double value) {
        if (!Double.isFinite(value) || value != Math.rint(value) || value < 1 || value > 65535) {
            return null;
        }
        return (int) value;
    }

    private CapabilityResult<Integer> debugAdapterUnavailable(String reason) {
        return CapabilityResult.failed(new CapabilityFailure(reason, ""));
    }

    private LspServerSession ensureStarted(Selection selection) throws IOException {
        synchronized (lock) {
            LspServerSession current = session;
            if (current != null && current.isLive()) {
                return current;
            }
            if (current != null) {
                session = null;
                current.close();
            }
            List<String> command = new ArrayList<>(List.of(selection.executable.toString()));
            selection.settings().args().ifPresent(command::addAll);
            String configuredRoot = selection.settings().workspaceRoot().orElse("");
            Path root = configuredRoot.isBlank()
                    ? Path.of(System.getProperty("user.dir"))
                    : Path.of(configuredRoot);
            String javaHome = selection.settings().javaHome().orElse("");
            Map<String, String> environment = javaHome.isBlank() ? Map.of() : Map.of("JAVA_HOME", javaHome.trim());
            LspServerSession.Launch launch = new LspServerSession.Launch(selection.profile(), command,
                    root, selection.settings().initializationOptions().orElse(null), environment);
            current = LspServerSession.start(launch, this::published);
            session = current;
            return current;
        }
    }

    /**
     * The selection of a health read: the Java runtime is taken from the last
     * check instead of being read again, so the health path never touches
     * the files of the Java installation.
     */
    private Selection selection() {
        if (profiles.profiles().isEmpty()) {
            return discoveredSelection();
        }
        Selection configured = configuredSelection();
        Optional<String> failure = runtimeFailure;
        if (configured.failure() == null && failure.isPresent()) {
            return Selection.unavailable(failure.get());
        }
        return configured;
    }

    /**
     * The selection of a request, which may block: without a live session the
     * Java runtime is checked again first, so a runtime installed or fixed
     * since the last check counts before the server starts.
     */
    private Selection requestSelection() {
        LspServerSession current = session;
        if (current == null || !current.isLive()) {
            checkRuntime();
        }
        return selection();
    }

    /**
     * Reads the Java runtime of the selected profile and publishes the result
     * for {@link #selection()}. It runs when the client is created and before
     * a launch, never on a health read.
     */
    private void checkRuntime() {
        Selection configured = configuredSelection();
        runtimeFailure = configured.failure() != null
                ? Optional.empty()
                : JavaRuntimeRequirement.failure(configured.profile(), configured.settings(), System.getenv());
    }

    /**
     * The selection without any configured profile: the language server found on
     * {@code PATH}, or the one-line reason when none is found. It runs only when a
     * health read or a request asks for the server.
     */
    private Selection discoveredSelection() {
        return discovery.discover()
                .map(found -> Selection.discovered(LanguageServerDiscovery.PROFILE, found.profile(),
                        found.executable()))
                .orElseGet(() -> Selection.unavailable(LanguageServerDiscovery.NO_SERVER_REASON));
    }

    private Selection configuredSelection() {
        Map<String, LspProfileConfig.Profile> configured = profiles.profiles();
        if (configured.isEmpty()) {
            return Selection.unavailable(LanguageServerDiscovery.NO_SERVER_REASON);
        }
        String picked = profiles.profile().orElse(null);
        if (picked != null) {
            LspProfileConfig.Profile settings = configured.get(picked);
            if (settings == null) {
                return Selection.unavailable("the profile '" + picked + "' is not configured; known profiles: "
                        + String.join(", ", configured.keySet()));
            }
            return of(picked, settings);
        }
        if (configured.size() == 1) {
            Map.Entry<String, LspProfileConfig.Profile> single = configured.entrySet().iterator().next();
            return of(single.getKey(), single.getValue());
        }
        return Selection.unavailable("several language server profiles are configured (" + String.join(", ",
                configured.keySet()) + "); set vintelli.lsp.profile to pick one");
    }

    private static Selection of(String profile, LspProfileConfig.Profile settings) {
        if (settings.command().orElse("").isBlank()) {
            return Selection.unavailable("the profile '" + profile + "' declares no command; set "
                    + "vintelli.lsp.profiles." + profile + ".command");
        }
        String command = settings.command().orElseThrow();
        Optional<Path> resolved = resolve(command, System.getenv("PATH"));
        if (resolved.isEmpty()) {
            return Selection.unavailable("the command '" + command + "' of profile '" + profile
                    + "' was not found; is the language server installed?");
        }
        return Selection.available(profile, settings, resolved.get());
    }

    /**
     * Only resolves the command: the health contract forbids blocking I O, so
     * no session start or reachability probe happens here.
     */
    static Optional<Path> resolve(String command, String path) {
        String trimmed = command.trim();
        if (trimmed.indexOf('/') >= 0 || trimmed.indexOf(File.separatorChar) >= 0) {
            Path candidate = Path.of(trimmed);
            return Files.isExecutable(candidate) ? Optional.of(candidate) : Optional.empty();
        }
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        for (String directory : path.split(File.pathSeparator)) {
            if (directory.isBlank()) {
                continue;
            }
            Path candidate = Path.of(directory).resolve(trimmed);
            if (Files.isExecutable(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /**
     * The configuration read of one selection: {@code profile} and
     * {@code executable} are non null with an empty {@code failure}.
     */
    record Selection(String profile, LspProfileConfig.Profile settings, Path executable, String failure,
            boolean discovered) {

        static Selection available(String profile, LspProfileConfig.Profile settings, Path executable) {
            return new Selection(profile, settings, executable, null, false);
        }

        static Selection discovered(String profile, LspProfileConfig.Profile settings, Path executable) {
            return new Selection(profile, settings, executable, null, true);
        }

        static Selection unavailable(String failure) {
            return new Selection(null, null, null, Objects.requireNonNull(failure), false);
        }
    }
}
