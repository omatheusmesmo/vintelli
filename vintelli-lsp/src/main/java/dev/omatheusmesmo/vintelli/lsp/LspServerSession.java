package dev.omatheusmesmo.vintelli.lsp;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.LineNumberReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;

import org.eclipse.lsp4j.CallHierarchyCapabilities;
import org.eclipse.lsp4j.CallHierarchyIncomingCall;
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams;
import org.eclipse.lsp4j.CallHierarchyItem;
import org.eclipse.lsp4j.CallHierarchyOutgoingCall;
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams;
import org.eclipse.lsp4j.CallHierarchyPrepareParams;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.ApplyWorkspaceEditResponse;
import org.eclipse.lsp4j.ClientInfo;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionCapabilities;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionKind;
import org.eclipse.lsp4j.CodeActionKindCapabilities;
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.CompletionCapabilities;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionOptions;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionCapabilities;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DocumentHighlight;
import org.eclipse.lsp4j.DocumentHighlightCapabilities;
import org.eclipse.lsp4j.DocumentSymbolCapabilities;
import org.eclipse.lsp4j.DocumentHighlightOptions;
import org.eclipse.lsp4j.DocumentHighlightParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentFormattingOptions;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentRangeFormattingOptions;
import org.eclipse.lsp4j.DocumentRangeFormattingParams;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.ExecuteCommandOptions;
import org.eclipse.lsp4j.ExecuteCommandParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverCapabilities;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.ImplementationCapabilities;
import org.eclipse.lsp4j.ImplementationParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.ReferenceContext;
import org.eclipse.lsp4j.ReferenceParams;
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior;
import org.eclipse.lsp4j.PrepareRenameParams;
import org.eclipse.lsp4j.PrepareRenameResult;
import org.eclipse.lsp4j.ReferencesCapabilities;
import org.eclipse.lsp4j.RenameCapabilities;
import org.eclipse.lsp4j.FoldingRange;
import org.eclipse.lsp4j.FoldingRangeCapabilities;
import org.eclipse.lsp4j.FoldingRangeProviderOptions;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.SelectionRange;
import org.eclipse.lsp4j.SelectionRangeCapabilities;
import org.eclipse.lsp4j.SelectionRangeParams;
import org.eclipse.lsp4j.SelectionRangeRegistrationOptions;
import org.eclipse.lsp4j.RenameParams;
import org.eclipse.lsp4j.SaveOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.SynchronizationCapabilities;
import org.eclipse.lsp4j.TextDocumentClientCapabilities;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.TextDocumentSyncOptions;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.TypeHierarchyCapabilities;
import org.eclipse.lsp4j.TypeHierarchyItem;
import org.eclipse.lsp4j.TypeHierarchyPrepareParams;
import org.eclipse.lsp4j.TypeHierarchySubtypesParams;
import org.eclipse.lsp4j.TypeHierarchySupertypesParams;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceEdit;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceSymbol;
import org.eclipse.lsp4j.WorkspaceSymbolParams;
import org.eclipse.lsp4j.jsonrpc.Endpoint;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.jsonrpc.json.JsonRpcMethod;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.messages.Either3;
import org.eclipse.lsp4j.services.LanguageServer;
import org.jboss.logging.Logger;

/**
 * One live LSP session over stdio: starts the language server process, hands
 * the streams to the LSP4J launcher, runs the initialize handshake and serves
 * the document sync notifications plus the feature requests. The launcher
 * executor is a cached pool of daemon threads owned by the session: a stock
 * LSP4J launcher creates non-daemon threads that keep a JVM (or a shell that
 * waits on the process) alive for about a minute after the last message
 * (measured in spike 47), so the executor is configured explicitly here.
 *
 * <p>Because the protocol channel is the stdout of the server process, the
 * stderr is drained into the log by a daemon thread; a server that fills its
 * stderr pipe would otherwise block forever.
 *
 * <p>Every URI this session sends (rootUri, workspace folders and document
 * notifications, and the requests that name a document) is built by
 * {@link #uriFor(Path)}, which canonicalizes the path first. A language server
 * resolves symbolic links before it publishes diagnostics, so a path that goes
 * through a link (for example {@code /var} on macOS or a symlinked checkout)
 * would otherwise never match the URI the server publishes under. The rule: an
 * existing path is resolved with {@code toRealPath()}; a path that does not
 * exist yet, or whose link is broken, resolves its longest existing ancestor
 * the same way and re-appends the remaining segments. Diagnostics are mapped
 * back to the path the caller passed, not to the resolved one.
 */
final class LspServerSession implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(LspServerSession.class);

    private static final Duration HANDSHAKE_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration EXIT_TIMEOUT = Duration.ofSeconds(5);

    private static final String CLASS_FILE_CONTENTS = "java/classFileContents";
    private static final String EXTENDED_CLIENT_CAPABILITIES = "extendedClientCapabilities";
    private static final String CLASS_FILE_CONTENTS_SUPPORT = "classFileContentsSupport";

    private final Launch launch;
    private final Process process;
    private final ExecutorService executor;
    private final LanguageServer server;
    private final Endpoint endpoint;
    private final Future<Void> listening;
    private final VintelliLanguageClient listener;
    private final InitializeResult initializeResult;
    private final Set<String> openDocuments = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> documentVersions = new ConcurrentHashMap<>();
    private final Object commandMonitor = new Object();
    private volatile boolean closed;

    /**
     * A resolved profile plus the launch command it turns into.
     *
     * @param profile profile name that identifies the session, for example {@code jdtls}
     * @param command full command of the server process, executable first
     * @param workspaceRoot existing directory used as server rootUri and working directory
     * @param initializationOptions raw JSON object or null
     * @param environment variables added to the environment the server process
     *        inherits, for example {@code JAVA_HOME} from {@code java.home}
     */
    record Launch(String profile, List<String> command, Path workspaceRoot, String initializationOptions,
            Map<String, String> environment) {

        public Launch {
            Objects.requireNonNull(profile, "profile");
            Objects.requireNonNull(command, "command");
            Objects.requireNonNull(workspaceRoot, "workspaceRoot");
            environment = environment == null ? Map.of() : Map.copyOf(environment);
        }
    }

    private LspServerSession(Launch launch, Process process, ExecutorService executor, LanguageServer server,
            Endpoint endpoint, Future<Void> listening, VintelliLanguageClient listener,
            InitializeResult initializeResult) {
        this.launch = launch;
        this.process = process;
        this.executor = executor;
        this.server = server;
        this.endpoint = endpoint;
        this.listening = listening;
        this.listener = listener;
        this.initializeResult = initializeResult;
    }

    /**
     * @param published receives the URI of every diagnostics publication, on the thread that reads the server
     */
    static LspServerSession start(Launch launch, Consumer<String> published) throws IOException {
        if (!Files.isDirectory(launch.workspaceRoot())) {
            throw new IOException("the workspace root " + launch.workspaceRoot() + " of profile '"
                    + launch.profile() + "' does not exist");
        }
        ProcessBuilder builder = new ProcessBuilder(launch.command());
        builder.directory(launch.workspaceRoot().toFile());
        builder.environment().putAll(launch.environment());
        Process process = builder.start();
        ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName("vintelli-lsp-" + launch.profile() + "-" + thread.getId());
            thread.setDaemon(true);
            return thread;
        });
        drainStderr(launch.profile(), process, executor);
        VintelliLanguageClient listener = new VintelliLanguageClient(published);
        try {
            Launcher<LanguageServer> launcher = clientLauncher(listener, process, executor);
            Future<Void> listening = launcher.startListening();
            LanguageServer server = launcher.getRemoteProxy();
            InitializeResult initializeResult = handshake(server, launch);
            return new LspServerSession(launch, process, executor, server, launcher.getRemoteEndpoint(), listening,
                    listener, initializeResult);
        } catch (InterruptedException | ExecutionException | TimeoutException | RuntimeException failure) {
            executor.shutdownNow();
            destroyTree(process);
            throw new IOException("failed to start the language server of profile '" + launch.profile() + "': "
                    + failureDetail(failure), failure);
        }
    }

    /**
     * The LSP4J client launcher that also knows the return type of the jdt.ls {@value #CLASS_FILE_CONTENTS} request,
     * without which LSP4J drops the answer.
     */
    private static Launcher<LanguageServer> clientLauncher(VintelliLanguageClient listener, Process process,
            ExecutorService executor) {
        Launcher.Builder<LanguageServer> builder = new Launcher.Builder<>() {
            @Override
            protected Map<String, JsonRpcMethod> getSupportedMethods() {
                Map<String, JsonRpcMethod> methods = new LinkedHashMap<>(super.getSupportedMethods());
                methods.put(CLASS_FILE_CONTENTS,
                        JsonRpcMethod.request(CLASS_FILE_CONTENTS, String.class, TextDocumentIdentifier.class));
                return methods;
            }
        };
        return builder.setLocalService(listener)
                .setRemoteInterface(LanguageServer.class)
                .setInput(process.getInputStream())
                .setOutput(process.getOutputStream())
                .setExecutorService(executor)
                .create();
    }

    String serverName() {
        if (initializeResult.getServerInfo() != null) {
            return initializeResult.getServerInfo().getName();
        }
        return launch.profile();
    }

    String profileName() {
        return launch.profile();
    }

    boolean isLive() {
        return !closed && !connectionLost();
    }

    /**
     * @return whether the server process ended or its output closed, which leaves
     *         no way to receive an answer
     */
    boolean connectionLost() {
        return !process.isAlive() || listening.isDone();
    }

    boolean supportsExecuteCommand(String command) {
        ExecuteCommandOptions options = initializeResult.getCapabilities().getExecuteCommandProvider();
        return options != null && options.getCommands() != null && options.getCommands().contains(command);
    }

    boolean supportsFormatting(boolean range) {
        ServerCapabilities capabilities = initializeResult.getCapabilities();
        if (range) {
            Either<Boolean, DocumentRangeFormattingOptions> provider = capabilities.getDocumentRangeFormattingProvider();
            return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
        }
        Either<Boolean, DocumentFormattingOptions> provider = capabilities.getDocumentFormattingProvider();
        return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
    }

    Object executeCommand(String command)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getWorkspaceService()
                .executeCommand(new ExecuteCommandParams(command, List.of()))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Runs one command of an action. The workspace edits the server asks for while the command runs
     * are answered by the sink, and only during this call: commands run one at a time.
     *
     * @return the number of workspace edit requests the server sent while the command ran
     */
    int executeCommand(String command, List<Object> arguments, CodeActionCapability.WorkspaceEditSink sink,
            Duration timeout) throws ExecutionException, InterruptedException, TimeoutException {
        synchronized (commandMonitor) {
            AtomicInteger requests = new AtomicInteger();
            listener.answerEdits(edit -> {
                requests.incrementAndGet();
                return answer(edit, sink);
            });
            try {
                server.getWorkspaceService()
                        .executeCommand(new ExecuteCommandParams(command, arguments))
                        .get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            } finally {
                listener.answerEdits(null);
            }
            return requests.get();
        }
    }

    private static ApplyWorkspaceEditResponse answer(WorkspaceEdit edit, CodeActionCapability.WorkspaceEditSink sink) {
        try {
            CodeActionCapability.WorkspaceEditSink.Decision decision = sink.accept(LspCodeActionMapper.editOf(edit));
            if (decision.accepted()) {
                return new ApplyWorkspaceEditResponse(true);
            }
            return VintelliLanguageClient.refused(decision.reason());
        } catch (LspCodeActionMapper.MalformedPayload malformed) {
            return VintelliLanguageClient.refused("the workspace edit is malformed: " + malformed.getMessage());
        } catch (RuntimeException failure) {
            return VintelliLanguageClient.refused(failureDetail(failure));
        }
    }

    Hover hover(String uri, Position position) throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .hover(new HoverParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    String classFileContents(String uri) throws ExecutionException, InterruptedException, TimeoutException {
        Object answer = endpoint.request(CLASS_FILE_CONTENTS, new TextDocumentIdentifier(uri))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        return answer instanceof String text ? text : "";
    }

    Either<List<? extends Location>, List<? extends LocationLink>> definition(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    Either<List<? extends Location>, List<? extends LocationLink>> implementation(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .implementation(new ImplementationParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<? extends Location> references(String uri, Position position, boolean includeDeclaration)
            throws ExecutionException, InterruptedException, TimeoutException {
        ReferenceParams params = new ReferenceParams(new TextDocumentIdentifier(uri), position,
                new ReferenceContext(includeDeclaration));
        return server.getTextDocumentService()
                .references(params)
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    boolean documentHighlightAdvertised() {
        Either<Boolean, DocumentHighlightOptions> provider = initializeResult.getCapabilities()
                .getDocumentHighlightProvider();
        return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
    }

    List<? extends DocumentHighlight> documentHighlight(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .documentHighlight(new DocumentHighlightParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    boolean foldingRangeAdvertised() {
        Either<Boolean, FoldingRangeProviderOptions> provider = initializeResult.getCapabilities()
                .getFoldingRangeProvider();
        return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
    }

    List<FoldingRange> foldingRange(String uri)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .foldingRange(new FoldingRangeRequestParams(new TextDocumentIdentifier(uri)))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    boolean selectionRangeAdvertised() {
        Either<Boolean, SelectionRangeRegistrationOptions> provider = initializeResult.getCapabilities()
                .getSelectionRangeProvider();
        return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
    }

    List<SelectionRange> selectionRange(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .selectionRange(new SelectionRangeParams(new TextDocumentIdentifier(uri), List.of(position)))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    Either<List<CompletionItem>, CompletionList> completion(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .completion(new CompletionParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    boolean completionResolveAdvertised() {
        CompletionOptions options = initializeResult.getCapabilities().getCompletionProvider();
        return options != null && Boolean.TRUE.equals(options.getResolveProvider());
    }

    CompletionItem resolveCompletion(CompletionItem item, Duration timeout)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .resolveCompletionItem(item)
                .get(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    List<CallHierarchyItem> prepareCallHierarchy(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .prepareCallHierarchy(new CallHierarchyPrepareParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior> prepareRename(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .prepareRename(new PrepareRenameParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * @return the edits of the rename; an empty answer of the server is an edit without changes
     */
    CodeActionCapability.WorkspaceEdit rename(String uri, Position position, String newName)
            throws ExecutionException, InterruptedException, TimeoutException {
        WorkspaceEdit edit = server.getTextDocumentService()
                .rename(new RenameParams(new TextDocumentIdentifier(uri), position, newName))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        return edit == null ? new CodeActionCapability.WorkspaceEdit(List.of(), List.of())
                : LspCodeActionMapper.editOf(edit);
    }

    List<Either<SymbolInformation, DocumentSymbol>> documentSymbol(String uri)
            throws ExecutionException, InterruptedException, TimeoutException {
        DocumentSymbolParams params = new DocumentSymbolParams(new TextDocumentIdentifier(uri));
        return server.getTextDocumentService()
                .documentSymbol(params)
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    Either<List<? extends SymbolInformation>, List<? extends WorkspaceSymbol>> workspaceSymbol(String query)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getWorkspaceService()
                .symbol(new WorkspaceSymbolParams(query))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<Either<Command, CodeAction>> codeAction(String uri, Range range, List<Diagnostic> diagnostics)
            throws ExecutionException, InterruptedException, TimeoutException {
        return codeAction(uri, range, diagnostics, List.of());
    }

    List<Either<Command, CodeAction>> codeAction(String uri, Range range, List<Diagnostic> diagnostics,
            List<String> kinds) throws ExecutionException, InterruptedException, TimeoutException {
        CodeActionContext context = kinds.isEmpty() ? new CodeActionContext(diagnostics)
                : new CodeActionContext(diagnostics, kinds);
        CodeActionParams params = new CodeActionParams(new TextDocumentIdentifier(uri), range, context);
        return server.getTextDocumentService()
                .codeAction(params)
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<? extends TextEdit> formatting(String uri, int tabSize, boolean insertSpaces)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .formatting(new DocumentFormattingParams(new TextDocumentIdentifier(uri),
                        new FormattingOptions(tabSize, insertSpaces)))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<? extends TextEdit> rangeFormatting(String uri, Range range, int tabSize, boolean insertSpaces)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .rangeFormatting(new DocumentRangeFormattingParams(new TextDocumentIdentifier(uri),
                        new FormattingOptions(tabSize, insertSpaces), range))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Asks the code action request for the source actions of one kind only, the way the protocol filters them
     * on the server side.
     */
    List<Either<Command, CodeAction>> organizeImports(String uri, Range range)
            throws ExecutionException, InterruptedException, TimeoutException {
        CodeActionParams params = new CodeActionParams(new TextDocumentIdentifier(uri), range,
                new CodeActionContext(List.of(), List.of(CodeActionKind.SourceOrganizeImports)));
        return server.getTextDocumentService()
                .codeAction(params)
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<CallHierarchyIncomingCall> incomingCalls(CallHierarchyItem item)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .callHierarchyIncomingCalls(new CallHierarchyIncomingCallsParams(item))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<CallHierarchyOutgoingCall> outgoingCalls(CallHierarchyItem item)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .callHierarchyOutgoingCalls(new CallHierarchyOutgoingCallsParams(item))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<TypeHierarchyItem> prepareTypeHierarchy(String uri, Position position)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .prepareTypeHierarchy(new TypeHierarchyPrepareParams(new TextDocumentIdentifier(uri), position))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<TypeHierarchyItem> supertypes(TypeHierarchyItem item)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .typeHierarchySupertypes(new TypeHierarchySupertypesParams(item))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    List<TypeHierarchyItem> subtypes(TypeHierarchyItem item)
            throws ExecutionException, InterruptedException, TimeoutException {
        return server.getTextDocumentService()
                .typeHierarchySubtypes(new TypeHierarchySubtypesParams(item))
                .get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    synchronized void openDocument(Path file, String content) {
        String uri = uriFor(file);
        if (openDocuments.contains(uri)) {
            return;
        }
        server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, languageIdOf(file), 1, content)));
        documentVersions.put(uri, 1);
        openDocuments.add(uri);
    }

    synchronized void synchronizeDocument(Path file, String content) {
        if (openDocuments.contains(uriFor(file))) {
            changeDocument(file, content);
        } else {
            openDocument(file, content);
        }
    }

    /**
     * Brings the server to the saved text and, when its sync options ask for it, tells it that the file was saved.
     */
    synchronized void saveDocument(Path file, String content) {
        synchronizeDocument(file, content);
        savedTextWanted().ifPresent(includeText -> server.getTextDocumentService().didSave(
                new DidSaveTextDocumentParams(new TextDocumentIdentifier(uriFor(file)),
                        includeText ? content : null)));
    }

    /**
     * @return empty when the server takes no save notification, otherwise whether it wants the text in it; a bare
     *         sync kind other than none asks for the notification without the text, as the reference client reads it
     */
    private Optional<Boolean> savedTextWanted() {
        Either<TextDocumentSyncKind, TextDocumentSyncOptions> sync = initializeResult.getCapabilities()
                .getTextDocumentSync();
        if (sync == null) {
            return Optional.empty();
        }
        if (sync.isLeft()) {
            return sync.getLeft() == TextDocumentSyncKind.None ? Optional.empty() : Optional.of(false);
        }
        Either<Boolean, SaveOptions> save = sync.getRight().getSave();
        if (save == null || save.isLeft() && !Boolean.TRUE.equals(save.getLeft())) {
            return Optional.empty();
        }
        return Optional.of(save.isRight() && Boolean.TRUE.equals(save.getRight().getIncludeText()));
    }

    synchronized void changeDocument(Path file, String content) {
        String uri = uriFor(file);
        if (!openDocuments.contains(uri)) {
            throw new IllegalStateException("the document " + uri + " is not open in this session");
        }
        int version = documentVersions.merge(uri, 1, Integer::sum);
        DidChangeTextDocumentParams change = new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(uri, version),
                List.of(new TextDocumentContentChangeEvent(content)));
        server.getTextDocumentService().didChange(change);
    }

    void closeDocument(Path file) {
        String uri = uriFor(file);
        if (openDocuments.remove(uri)) {
            server.getTextDocumentService().didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(uri)));
            documentVersions.remove(uri);
        }
    }

    boolean isOpen(Path file) {
        return openDocuments.contains(uriFor(file));
    }

    /**
     * Runs one document notification and waits for the diagnostics the server
     * pushes next for the file. The publication count is read before the
     * notification is sent, so a push that races the notification is never
     * missed.
     */
    List<Diagnostic> publishAndAwait(Path file, Runnable notification, Duration timeout)
            throws InterruptedException, TimeoutException {
        String uri = uriFor(file);
        int previous = listener.publicationCount(uri);
        notification.run();
        if (!listener.awaitPublicationAfter(uri, previous, timeout)) {
            throw new TimeoutException("no diagnostics for " + uri + " within " + timeout.toSeconds() + "s");
        }
        return listener.knownDiagnostics(uri);
    }

    List<Diagnostic> knownDiagnostics(Path file) {
        return listener.knownDiagnostics(uriFor(file));
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            server.shutdown().get(SHUTDOWN_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } catch (Exception shutdownFailure) {
            LOG.debug("the language server of profile '" + launch.profile() + "' answered shutdown with '"
                    + failureDetail(shutdownFailure) + "'", shutdownFailure);
        }
        try {
            server.exit();
        } catch (RuntimeException exitFailure) {
            LOG.debug("the exit notification of profile '" + launch.profile() + "' failed", exitFailure);
        }
        if (!awaitExit(EXIT_TIMEOUT)) {
            LOG.warn("the language server of profile '" + launch.profile() + "' did not exit after the exit"
                    + " notification; its process and descendants are destroyed");
            destroyTree(process);
        }
        executor.shutdownNow();
    }

    /**
     * @param timeout how long the server may take to leave after the exit notification
     * @return whether the process left within the timeout; an interrupted wait
     *         destroys the process tree and reports false
     */
    boolean awaitExit(Duration timeout) {
        try {
            return process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            destroyTree(process);
            return false;
        }
    }

    /**
     * The descendants are collected before the parent is killed, because a
     * launcher script such as the jdtls wrapper spawns the Java child that
     * holds the real work and it is re-parented once the parent is gone. Each
     * process is awaited, so no handle on the workspace is still open when the
     * caller goes on (Windows refuses to delete a directory in use).
     */
    private static void destroyTree(Process process) {
        List<ProcessHandle> tree = new ArrayList<>(process.descendants().toList());
        tree.add(process.toHandle());
        tree.forEach(ProcessHandle::destroyForcibly);
        for (ProcessHandle handle : tree) {
            try {
                handle.onExit().get(EXIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | TimeoutException ignored) {
                LOG.debug("a process of the language server tree did not report its exit in time");
            }
        }
    }

    private static void drainStderr(String profile, Process process, ExecutorService executor) {
        executor.submit(() -> {
            try (LineNumberReader reader = new LineNumberReader(
                    new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    LOG.debug("language server '" + profile + "' stderr: " + line);
                }
            } catch (IOException ignored) {
            }
        });
    }

    /**
     * Runs the initialize request first: until its result arrives, the protocol
     * does not allow any other message, so the handshake timeout is the upper
     * bound of the session creation.
     */
    private static InitializeResult handshake(LanguageServer server, Launch launch)
            throws InterruptedException, ExecutionException, TimeoutException {
        InitializeParams params = new InitializeParams();
        params.setProcessId((int) ProcessHandle.current().pid());
        params.setClientInfo(new ClientInfo("vintelli", applicationVersion()));
        params.setRootUri(uriFor(launch.workspaceRoot()));
        params.setWorkspaceFolders(List.of(new WorkspaceFolder(uriFor(launch.workspaceRoot()), launch.profile())));
        params.setCapabilities(clientCapabilities());
        params.setInitializationOptions(initializationOptions(launch.initializationOptions()));
        InitializeResult result = server.initialize(params).get(HANDSHAKE_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        if (result == null || result.getCapabilities() == null) {
            throw new ExecutionException(new IllegalStateException("the initialize result was empty"));
        }
        server.initialized(new InitializedParams());
        return result;
    }

    /**
     * jdt.ls only names declarations inside the JDK and other jars, such as the supertypes of a class, for a client
     * that says it can read their source through {@code java/classFileContents}. The configured options are kept, a
     * value they set for the same key wins, and options that are not a JSON object are handed over untouched.
     */
    private static JsonElement initializationOptions(String configured) {
        JsonElement options = configured == null || configured.isBlank() ? new JsonObject()
                : JsonParser.parseString(configured);
        if (options.isJsonObject()) {
            JsonObject root = options.getAsJsonObject();
            if (!root.has(EXTENDED_CLIENT_CAPABILITIES)) {
                root.add(EXTENDED_CLIENT_CAPABILITIES, new JsonObject());
            }
            JsonElement extended = root.get(EXTENDED_CLIENT_CAPABILITIES);
            if (extended.isJsonObject() && !extended.getAsJsonObject().has(CLASS_FILE_CONTENTS_SUPPORT)) {
                extended.getAsJsonObject().addProperty(CLASS_FILE_CONTENTS_SUPPORT, true);
            }
        }
        return options;
    }

    /**
     * Without {@code hierarchicalDocumentSymbolSupport} a server answers {@code textDocument/documentSymbol} with a
     * flat list of {@code SymbolInformation}, which loses the nesting the outline, breadcrumbs, sticky scopes and
     * gutter markers read.
     */
    private static DocumentSymbolCapabilities documentSymbolCapabilities() {
        DocumentSymbolCapabilities symbols = new DocumentSymbolCapabilities();
        symbols.setHierarchicalDocumentSymbolSupport(Boolean.TRUE);
        return symbols;
    }

    private static FoldingRangeCapabilities foldingCapabilities() {
        FoldingRangeCapabilities folding = new FoldingRangeCapabilities();
        folding.setLineFoldingOnly(Boolean.TRUE);
        return folding;
    }

    private static ClientCapabilities clientCapabilities() {
        WorkspaceClientCapabilities workspace = new WorkspaceClientCapabilities();
        workspace.setWorkspaceFolders(true);
        TextDocumentClientCapabilities textDocument = new TextDocumentClientCapabilities();
        SynchronizationCapabilities synchronization = new SynchronizationCapabilities();
        synchronization.setDidSave(Boolean.TRUE);
        textDocument.setSynchronization(synchronization);
        HoverCapabilities hover = new HoverCapabilities();
        hover.setContentFormat(List.of(MarkupKind.MARKDOWN));
        textDocument.setHover(hover);
        textDocument.setDefinition(new DefinitionCapabilities());
        textDocument.setDocumentSymbol(documentSymbolCapabilities());
        textDocument.setReferences(new ReferencesCapabilities());
        textDocument.setImplementation(new ImplementationCapabilities());
        textDocument.setDocumentHighlight(new DocumentHighlightCapabilities());
        textDocument.setSelectionRange(new SelectionRangeCapabilities());
        textDocument.setFoldingRange(foldingCapabilities());
        textDocument.setCompletion(new CompletionCapabilities());
        textDocument.setCodeAction(codeActionCapabilities());
        textDocument.setRename(new RenameCapabilities(Boolean.TRUE, Boolean.FALSE));
        textDocument.setTypeHierarchy(new TypeHierarchyCapabilities(Boolean.FALSE));
        textDocument.setCallHierarchy(new CallHierarchyCapabilities());
        ClientCapabilities capabilities = new ClientCapabilities();
        capabilities.setWorkspace(workspace);
        capabilities.setTextDocument(textDocument);
        return capabilities;
    }

    /**
     * Literal code actions with preferred marks and no lazy resolve: the editor
     * applies the edit the server sends with the action, so no data round trip
     * is advertised.
     */
    private static CodeActionCapabilities codeActionCapabilities() {
        CodeActionKindCapabilities kinds = new CodeActionKindCapabilities(List.of(CodeActionKind.QuickFix,
                CodeActionKind.Refactor, CodeActionKind.RefactorExtract, CodeActionKind.RefactorInline,
                CodeActionKind.RefactorRewrite, CodeActionKind.Source, CodeActionKind.SourceOrganizeImports));
        CodeActionCapabilities capabilities = new CodeActionCapabilities(
                new CodeActionLiteralSupportCapabilities(kinds), Boolean.FALSE);
        capabilities.setIsPreferredSupport(Boolean.TRUE);
        return capabilities;
    }

    private static String applicationVersion() {
        return System.getProperty("quarkus.application.version", "dev");
    }

    static String uriFor(Path file) {
        return canonicalPath(file).toUri().toString();
    }

    /**
     * @return the path with its symbolic links resolved, see the class
     *         documentation for the rule that also covers missing files
     */
    static Path canonicalPath(Path file) {
        Path given = file.toAbsolutePath();
        try {
            return given.toRealPath();
        } catch (IOException notResolvable) {
            return resolveThroughExistingAncestor(given.normalize());
        }
    }

    private static Path resolveThroughExistingAncestor(Path absolute) {
        Deque<Path> missing = new ArrayDeque<>();
        Path existing = absolute;
        while (existing != null && !Files.exists(existing)) {
            missing.push(existing.getFileName());
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        try {
            Path resolved = existing.toRealPath();
            for (Path segment : missing) {
                resolved = resolved.resolve(segment);
            }
            return resolved;
        } catch (IOException unresolvable) {
            return absolute;
        }
    }

    /**
     * The target of a location comes back as a URI from the server, which may
     * point outside the worktree; anything that is not a file URI stays a URI.
     */
    static String fileFor(String uri) {
        if (uri != null && uri.startsWith("file:")) {
            try {
                return Path.of(URI.create(uri)).toString();
            } catch (RuntimeException invalid) {
                return uri;
            }
        }
        return uri;
    }

    private static String languageIdOf(Path file) {
        String name = file.getFileName().toString();
        int extension = name.lastIndexOf('.');
        return switch (extension < 0 ? "" : name.substring(extension)) {
            case ".java" -> "java";
            case ".kt" -> "kotlin";
            case ".scala" -> "scala";
            case ".xml" -> "xml";
            default -> "plaintext";
        };
    }

    static String failureDetail(Throwable failure) {
        String message = failure.getMessage();
        if ((message == null || message.isBlank()) && failure.getCause() != null) {
            message = failure.getCause().getMessage();
        }
        if (message == null || message.isBlank()) {
            message = failure.getClass().getSimpleName();
        }
        return message.length() > 200 ? message.substring(0, 200) : message;
    }
}

