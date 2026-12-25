package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.ShellEditorPalette;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.ContextAttachment;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability.SourceRange;
import dev.omatheusmesmo.vintelli.api.capability.CompletionCapability.Replacement;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability.WorkspaceEdit;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability.WorkspaceEdit.DocumentEdit;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability.WorkspaceEdit.TextEdit;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.tui.Keys;
import dev.omatheusmesmo.vintelli.tui.OverlayInput;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.ToolWindow;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.omatheusmesmo.vintelli.tui.icons.JavaTypeKind;
import dev.omatheusmesmo.vintelli.tui.icons.JavaTypeKinds;
import dev.omatheusmesmo.vintelli.tui.keymap.ConfigDirectory;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.omatheusmesmo.vintelli.tui.keymap.Keymap;
import dev.omatheusmesmo.vintelli.tui.keymap.KeymapProfile;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Built-in adapter. All document, element and external inspection access shares this monitor. */
@Singleton
public final class BuiltinEditor implements EditorBridge, ToolWindow {
    public enum CloseResult { CLOSED, CONFIRM_REQUIRED, EMPTY }
    public record TabView(String file, boolean dirty, boolean active) {}
    public record DocumentView(String file, String text, int line, int column, boolean dirty) {}
    public record RecentLocation(Path file, int line, boolean changed) {}
    /** The file and the caret, the position a language server names the enclosing ranges of. */
    public record SelectionSpot(Path file, int line, int column) {}

    /** A breakpoint of the project with the file and the zero based row it marks, disabled ones included. */
    public record ProjectBreakpoint(Path file, int row, DebugCapability.SourceBreakpoint breakpoint) {}
    public enum PointerGesture { PRESS, DRAG, RELEASE, SCROLL_UP, SCROLL_DOWN }
    /**
     * Caret, selection and viewport after pointer input. Line and column are document positions;
     * the scroll values are the displayed view, which differs from the document after an import fold.
     */
    public record PointerState(int line, int column, int anchorLine, int anchorColumn, String selectedText,
            int scrollRow, int scrollCol) {}
    public record StatusBarInfo(int line, int column, String encoding, String lineSeparator, String indent,
            boolean readOnly) {}
    public static final int TAB_BAR_ROWS = EditorTabBarElement.ROWS;
    public static final String TEXT_AREA_ID = "editor-text-area";
    public static final String DIFF_ID = "editor-diff";
    private static final int WHEEL_ROWS = 3;
    private static final int DEFAULT_STICKY_LINES = 3;
    private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;
    private static final Keymap DEFAULT_KEYMAP = Keymap.ofProfile(KeymapProfile.DEFAULT, List.of());
    private final List<EditorDocument> documents = new ArrayList<>();
    private final List<DiffTab> diffs = new ArrayList<>();
    private final Supplier<ShellEditorPalette> palette;
    private final Instance<CapabilityRegistry> capabilities;
    private final EditorElement element;
    private Path project;
    private EditorSessionStore sessionStore;
    private BreakpointStore breakpointStore;
    private ExceptionBreakpointStore exceptionBreakpointStore;
    private final Object exceptionSyncLock = new Object();
    private DebugCapability.ExceptionBreakpoints exceptionBreakpoints = DebugCapability.ExceptionBreakpoints.DEFAULT;
    private boolean exceptionBreakpointsLoaded;
    private final Map<Path, Map<Integer, DebugCapability.SourceBreakpoint>> breakpoints = new HashMap<>();
    private BookmarkStore bookmarkStore;
    private final Map<Path, NavigableMap<Integer, Bookmark>> bookmarks = new HashMap<>();
    private final Map<Path, Integer> executionLines = new HashMap<>();
    private List<DebugCapability.StepInTarget> stepTargets = List.of();
    private Path stepTargetFile;
    private int stepTargetFrameLine;
    private int stepTargetSelected;
    private Predicate<KeyEvent> stepTargetKeys = key -> false;
    private final Map<Path, Object> breakpointSyncLocks = new HashMap<>();
    private long breakpointGeneration;
    private int active = -1;
    private int activeDiff = -1;
    private Path pendingClose;
    private String status = "Open a file from Project or Go to File";
    private boolean sessionLoaded;
    private boolean menuNavigationActive;
    private BooleanSupplier typedInputOverlayOpen = () -> false;
    private String focusRequest;
    private boolean executionLineRevealed;
    private Map<String, VersionControlCapability.State> vcsStates = Map.of();
    private final VcsChanges changes = new VcsChanges(Runnable::run);
    private final VcsChanges agentChanges = new VcsChanges(Runnable::run);
    private Set<String> agentUnreviewed = Set.of();
    private VcsChangePopup.Model changePopup;
    private long textGeneration;
    private EditorDocument observedChangeDocument;
    private long observedChangeGeneration = -1;
    private FileIcons icons;
    private JavaTypeKinds javaKinds;
    private final EditorClipboard clipboard;
    private Supplier<Keymap> keymap;
    private CompletionController completion;
    private QuickDocumentationController quickDocumentation;
    private UsageHighlightController usageHighlights;
    private LinkHoverController linkHover;
    private StickyScopeController stickyScopes;
    private GutterNavigationController gutterNavigation;
    private FoldingController folding;
    private int stickyLines = DEFAULT_STICKY_LINES;
    private volatile Consumer<Path> savedListener = file -> { };
    private final NavigationHistory navigationHistory = new NavigationHistory();

    @Inject
    public BuiltinEditor(@ConfigProperty(name = "vintelli.local.project-root") Optional<String> configuredRoot,
            Instance<ShellThemes> themes, Instance<CapabilityRegistry> capabilities,
            @ConfigProperty(name = "vintelli.tui.editor.sticky-lines", defaultValue = "3") int configuredStickyLines) {
        this(configuredRoot.filter(value -> !value.isBlank()).map(Path::of).orElse(Path.of("")), null,
                () -> themes.get().editorPalette(), capabilities);
        stickyLines = Math.max(0, configuredStickyLines);
        Path config = ConfigDirectory.configRoot(ConfigDirectory.sharedConfigDir(), System.getenv("XDG_CONFIG_HOME"),
                System.getenv("APPDATA"), System.getProperty("user.home"));
        if (config != null) {
            sessionStore = new EditorSessionStore(config.resolve("vintelli/editor-tabs").resolve(projectKey(project) + ".properties"));
            breakpointStore = new BreakpointStore(config.resolve("vintelli/editor-tabs")
                    .resolve(projectKey(project) + ".breakpoints.properties"));
            bookmarkStore = new BookmarkStore(config.resolve("vintelli/editor-tabs")
                    .resolve(projectKey(project) + ".bookmarks.properties"));
            exceptionBreakpointStore = new ExceptionBreakpointStore(config.resolve("vintelli/editor-tabs")
                    .resolve(projectKey(project) + ".exceptions.properties"));
        }
    }

    /** Explicit root and private session path for tests and embedding; null disables persistence. */
    public BuiltinEditor(Path project, Path sessionFile, Supplier<ShellEditorPalette> palette) {
        this(project, sessionFile, palette, new NativeSystemClipboard(System.getenv("PATH")), BuiltinEditor::writeTerminal);
    }

    /**
     * Explicit clipboard and terminal output for tests and embedding. The terminal receives the
     * OSC 52 sequence of each copy; the system clipboard is the platform tool access.
     */
    public BuiltinEditor(Path project, Path sessionFile, Supplier<ShellEditorPalette> palette,
            SystemClipboard systemClipboard, Consumer<String> terminal) {
        this(project, sessionFile, palette, systemClipboard, terminal, null);
    }

    BuiltinEditor(Path project, Path sessionFile, Supplier<ShellEditorPalette> palette,
            Instance<CapabilityRegistry> capabilities) {
        this(project, sessionFile, palette, new NativeSystemClipboard(System.getenv("PATH")),
                BuiltinEditor::writeTerminal, capabilities);
    }

    private BuiltinEditor(Path project, Path sessionFile, Supplier<ShellEditorPalette> palette,
            SystemClipboard systemClipboard, Consumer<String> terminal, Instance<CapabilityRegistry> capabilities) {
        Path absoluteProject = project.toAbsolutePath().normalize();
        try {
            this.project = absoluteProject.toRealPath();
        } catch (IOException unavailable) {
            this.project = absoluteProject;
        }
        this.palette = palette;
        this.capabilities = capabilities;
        sessionStore = sessionFile == null ? null : new EditorSessionStore(sessionFile);
        clipboard = new EditorClipboard(systemClipboard, terminal);
        breakpointStore = sessionFile == null ? null : new BreakpointStore(sessionFile.resolveSibling(
                sessionFile.getFileName() + ".breakpoints"));
        bookmarkStore = sessionFile == null ? null : new BookmarkStore(sessionFile.resolveSibling(
                sessionFile.getFileName() + ".bookmarks"));
        exceptionBreakpointStore = sessionFile == null ? null : new ExceptionBreakpointStore(
                sessionFile.resolveSibling(sessionFile.getFileName() + ".exceptions"));
        element = new EditorElement(this);
    }

    private static void writeTerminal(String sequence) {
        System.out.print(sequence);
        System.out.flush();
    }

    @Override public String identifier() { return "builtin"; }
    @Override public ProviderHealth health() { return ProviderHealth.available(); }
    @Override public String provenance() { return "built-in TamboUI TextArea editor"; }
    @Override public String id() { return "editor"; }
    @Override public String title() { return "Editor"; }
    @Override public char shortcut() { return '5'; }
    @Override public int ordinal() { return 40; }
    @Override public boolean capturesInput() { return true; }
    @Override public boolean handleKey(KeyEvent key) {
        if (answersCloseConfirmation(key)) { confirmClose(key.isCharIgnoreCase('y')); return true; }
        return element.handleKeyEvent(key, true).isHandled();
    }


    public synchronized boolean answersCloseConfirmation(KeyEvent key) {
        return closeConfirmationPending()
                && (key.isCharIgnoreCase('y') || key.isCharIgnoreCase('n') || Keys.is(key, KeyCode.ESCAPE));
    }

    @Override public boolean shouldHandleKeyBeforeShell(KeyEvent key) { return Keys.is(key, KeyCode.ESCAPE) && (findOpen() || changePopupOpen()); }
    @Override public synchronized void render(Frame frame, Rect area) {
        element.render(frame, area, DefaultRenderContext.createEmpty());
    }

    public Element element() { return element; }
    public synchronized boolean hasDocument() {
        ensureSession();
        return document() != null;
    }
    synchronized FileIcons icons() {
        if (icons == null) {
            icons = FileIcons.resolve();
        }
        return icons;
    }
    public synchronized void useJavaTypeKinds(JavaTypeKinds kinds) {
        javaKinds = kinds;
    }
    synchronized JavaTypeKind javaKindOf(String projectRelativeFile) {
        return javaKinds == null ? null : javaKinds.kindOf(project.resolve(projectRelativeFile).normalize());
    }
    public synchronized void renderTabBar(Frame frame, Rect area, RenderContext context, boolean focused, String focusMark) {
        element.renderTabBar(frame, area, context, focused, focusMark);
    }
    public synchronized void renderTabBar(Frame frame, Rect area, RenderContext context, boolean focused, String focusMark,
            boolean unicode) {
        element.renderTabBar(frame, area, context, focused, focusMark, unicode);
    }
    public synchronized int tabAt(int x, int y) {
        return element.tabAt(x, y);
    }
    public synchronized int closeTabAt(int x, int y) {
        return element.closeTabAt(x, y);
    }
    public synchronized int anyTabAt(int x, int y) {
        return element.anyTabAt(x, y);
    }
    public synchronized boolean hoverTabBar(int x, int y) {
        return element.hoverTabBar(x, y);
    }
    public synchronized boolean handlePointer(MouseEvent event) {
        DiffTab diff = activeDiffTab();
        if (diff != null) {
            if (!event.isScroll() || !element.renderedArea().contains(event.x(), event.y())) {
                return false;
            }
            diff.scrollBy(event.kind() == MouseEventKind.SCROLL_UP ? -WHEEL_ROWS : WHEEL_ROWS);
            return true;
        }
        return element.handleMouse(event);
    }
    public synchronized void cancelPointer() {
        element.cancelPointer();
    }
    /** Places the caret under a press over the document text, without a drag selection. */
    public synchronized boolean placeCaretAt(MouseEvent event) {
        return element.placeCaret(event);
    }
    public synchronized Optional<PointerState> pointerState() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        SelectionCursor selection = document.selection();
        return Optional.of(new PointerState(document.row(), document.column(), selection.anchorRow(),
                selection.anchorCol(), document.selectedText(), document.scrollRow(), document.scrollCol()));
    }
    /**
     * Lays the active document out in a viewport of the given size, then routes one pointer gesture
     * through {@link #handlePointer} exactly as the shell does. Used by the gated inspection surface.
     */
    public synchronized Optional<PointerState> routePointer(PointerGesture gesture, int x, int y, int width, int height) {
        Rect area = new Rect(0, 0, width, height);
        render(Frame.forTesting(Buffer.empty(area)), area);
        MouseEvent event = switch (gesture) {
            case PRESS -> MouseEvent.press(MouseButton.LEFT, x, y);
            case DRAG -> MouseEvent.drag(MouseButton.LEFT, x, y);
            case RELEASE -> MouseEvent.release(MouseButton.LEFT, x, y);
            case SCROLL_UP -> MouseEvent.scrollUp(x, y);
            case SCROLL_DOWN -> MouseEvent.scrollDown(x, y);
        };
        handlePointer(event);
        return pointerState();
    }
    public synchronized void menuNavigationActive(boolean active) { menuNavigationActive = active; }
    synchronized boolean menuNavigationActive() { return menuNavigationActive; }
    /** True while a shell overlay or prompt that takes typed text is open, so the text area yields every key to the shell. */
    synchronized boolean overlayInputActive() { return typedInputOverlayOpen.getAsBoolean(); }
    /** Sets the supplier that reports whether a typed-input overlay is open. It is read on every key press, so closing an overlay needs no explicit reset. */
    public synchronized void typedInputOverlayState(BooleanSupplier open) { typedInputOverlayOpen = open; }
    public synchronized Path project() { return project; }
    public synchronized String status() { return status; }
    synchronized ShellEditorPalette palette() { return palette.get(); }
    synchronized String consumeFocusRequest() {
        String requested = focusRequest;
        focusRequest = null;
        return requested;
    }
    /**
     * The element the focus moves to on this frame, or null to leave it where it is. A revealed execution line
     * only follows the focus from one editor surface to another: a tool window or a panel that holds the keyboard
     * keeps it, so the keys typed there never reach the source.
     */
    synchronized String consumeFocusRequest(String focusedId) {
        boolean revealed = executionLineRevealed;
        executionLineRevealed = false;
        String requested = consumeFocusRequest();
        if (requested == null && revealed && isEditorSurface(focusedId)) {
            return activeDiff >= 0 ? DIFF_ID : TEXT_AREA_ID;
        }
        return requested;
    }
    private static boolean isEditorSurface(String focusedId) {
        return focusedId == null || DIFF_ID.equals(focusedId) || TEXT_AREA_ID.equals(focusedId)
                || "editor-panel".equals(focusedId) || "editor-content".equals(focusedId);
    }
    public synchronized void requestFocus() { focusRequest = activeDiff >= 0 ? DIFF_ID : TEXT_AREA_ID; }
    synchronized EditorDocument document() { return activeDiff >= 0 || active < 0 ? null : documents.get(active); }

    synchronized Map<Integer, DebugCapability.SourceBreakpoint> breakpoints(EditorDocument document) {
        return Map.copyOf(breakpoints.getOrDefault(document.file(), Map.of()));
    }

    synchronized boolean executionLine(EditorDocument document, int first, int last) {
        int line = executionLines.getOrDefault(document.file(), -1);
        return line >= first && line <= last;
    }

    @Override public synchronized void showStepTargets(DebugCapability.DebugFrame frame,
            List<DebugCapability.StepInTarget> targets, int selected) {
        stepTargetSelected = selected;
        if (stepTargets.equals(targets)) return;
        clearStepTargets();
        if (frame == null || frame.sourcePath().isBlank() || project == null) return;
        try {
            Path source = Path.of(frame.sourcePath()).toAbsolutePath().normalize();
            if (Files.exists(source)) source = source.toRealPath();
            if (!source.startsWith(project.toAbsolutePath().normalize())) return;
            if (open(new EditorBridge.OpenRequest(source, frame.line() - 1))
                    instanceof CapabilityResult.Ok<EditorBridge.Opened> opened) {
                stepTargets = List.copyOf(targets);
                stepTargetFile = opened.value().file();
                stepTargetFrameLine = frame.line();
                stepTargetSelected = selected;
                requestFocus();
            }
        } catch (IOException | RuntimeException failure) {
            status = "Cannot highlight the step targets: " + (failure.getMessage() == null
                    ? failure.getClass().getSimpleName() : failure.getMessage());
        }
    }

    @Override public synchronized void clearStepTargets() {
        stepTargets = List.of();
        stepTargetFile = null;
    }

    /** One highlighted call: a zero based document row and character columns, the end exclusive. */
    record StepTargetSpan(int index, int row, int start, int end, boolean selected) { }

    /**
     * The highlights of the shown step targets in {@code document}. A call range ends before its argument list,
     * so the ranges of nested calls do not cover each other.
     */
    synchronized List<StepTargetSpan> stepTargetSpans(EditorDocument document) {
        if (stepTargets.isEmpty() || !document.file().equals(stepTargetFile)) return List.of();
        List<StepTargetSpan> spans = new ArrayList<>();
        for (int index = 0; index < stepTargets.size(); index++) {
            DebugCapability.StepInTarget target = stepTargets.get(index);
            int row = (target.line() > 0 ? target.line() : stepTargetFrameLine) - 1;
            if (target.column() < 1 || document.viewRow(row) < 0 || document.viewRow(row) >= document.state().lineCount()) {
                continue;
            }
            String line = document.state().getLine(document.viewRow(row));
            int start = Math.min(target.column() - 1, line.length());
            int end = target.endColumn() > target.column() && (target.endLine() == 0 || target.endLine() == row + 1)
                    ? Math.min(target.endColumn() - 1, line.length()) : line.length();
            int arguments = line.indexOf('(', start);
            if (arguments > start && arguments < end) end = arguments;
            if (end > start) spans.add(new StepTargetSpan(index, row, start, end, index == stepTargetSelected));
        }
        return spans;
    }

    public synchronized void attachStepTargetKeys(Predicate<KeyEvent> keys) {
        stepTargetKeys = keys;
    }

    synchronized boolean stepTargetKey(KeyEvent event) {
        return !stepTargets.isEmpty() && stepTargetKeys.test(event);
    }

    /** The index of the highlighted call under a screen cell, or -1. */
    public synchronized int stepTargetAt(int x, int y) {
        return element.stepTargetAt(x, y);
    }

    @Override public synchronized void updateExecutionLocation(DebugCapability.DebugFrame frame) {
        executionLines.clear();
        clearStepTargets();
        if (frame == null || frame.sourcePath().isBlank()) return;
        try {
            Path source = Path.of(frame.sourcePath()).toAbsolutePath().normalize();
            if (Files.exists(source)) source = source.toRealPath();
            if (project != null && source.startsWith(project.toAbsolutePath().normalize())) {
                CapabilityResult<EditorBridge.Opened> opened = reveal(new EditorBridge.OpenRequest(source, frame.line() - 1));
                if (opened instanceof CapabilityResult.Failed<EditorBridge.Opened> failed) {
                    status = "Cannot reveal debugger frame: " + failed.failure().reason();
                    return;
                }
                source = ((CapabilityResult.Ok<EditorBridge.Opened>) opened).value().file();
            } else {
                status = "Stopped frame is outside the project; the built-in editor cannot reveal it";
            }
            executionLines.put(source, frame.line() - 1);
        } catch (IOException | RuntimeException failure) {
            status = "Cannot reveal debugger frame: " + (failure.getMessage() == null
                    ? failure.getClass().getSimpleName() : failure.getMessage());
        }
    }

    private CapabilityResult<EditorBridge.Opened> reveal(EditorBridge.OpenRequest request) {
        String pending = focusRequest;
        CapabilityResult<EditorBridge.Opened> opened = open(request);
        focusRequest = pending;
        executionLineRevealed |= !opened.isFailure();
        return opened;
    }

    public synchronized Optional<DebugCapability.SourceBreakpoint> breakpointAtCaret() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(breakpoints.getOrDefault(document.file(), Map.of()).get(document.row()));
    }

    public synchronized boolean editBreakpointAtCaret(BreakpointEditorOverlay.Edit edit) {
        EditorDocument document = document();
        Optional<DebugCapability.SourceBreakpoint> current = breakpointAtCaret();
        if (document == null || current.isEmpty()) {
            status = "Set a breakpoint on this line before editing it";
            return false;
        }
        String problem = edit.problem();
        if (problem != null) {
            status = "Breakpoint rejected: " + problem;
            return false;
        }
        DebugCapability.SourceBreakpoint point = current.get();
        DebugCapability.SourceBreakpoint updated = new DebugCapability.SourceBreakpoint(point.sourcePath(),
                point.line(), DebugCapability.BreakpointState.PENDING, "", null, point.sourcePath(),
                edit.condition(), edit.logMessage(), edit.hitCondition(), point.enabled());
        breakpoints.get(document.file()).put(document.row(), updated);
        breakpointGeneration++;
        syncBreakpoints(document.file());
        persistBreakpoints();
        status = updated.isLogpoint() ? "Logpoint saved" : "Breakpoint saved";
        return true;
    }

    private static Map<Integer, String> detailsOf(Map<Integer, DebugCapability.SourceBreakpoint> points,
            Function<DebugCapability.SourceBreakpoint, String> detail) {
        return points.entrySet().stream().filter(entry -> !detail.apply(entry.getValue()).isBlank())
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> detail.apply(entry.getValue())));
    }

    private static String breakpointIdentity(DebugCapability.SourceBreakpoint point) {
        return point.line() + ":" + point.condition() + ":" + point.logMessage() + ":" + point.hitCondition();
    }

    private static List<String> sentIdentities(Map<Integer, DebugCapability.SourceBreakpoint> points) {
        return identities(points.values().stream().filter(DebugCapability.SourceBreakpoint::enabled).toList());
    }

    private static List<String> identities(Collection<DebugCapability.SourceBreakpoint> points) {
        return points.stream().map(BuiltinEditor::breakpointIdentity).toList();
    }

    /** The provider's verdict on the enabled breakpoints, with the disabled ones kept as they are. */
    private static Map<Integer, DebugCapability.SourceBreakpoint> withDisabledKept(
            Map<Integer, DebugCapability.SourceBreakpoint> current, Collection<DebugCapability.SourceBreakpoint> applied) {
        Map<Integer, DebugCapability.SourceBreakpoint> merged = new TreeMap<>();
        for (DebugCapability.SourceBreakpoint point : applied) {
            merged.put(point.line() - 1, point);
        }
        current.forEach((line, point) -> {
            if (!point.enabled()) {
                merged.put(line, point);
            }
        });
        return merged;
    }

    synchronized boolean toggleBreakpoint(int line) {
        EditorDocument document = document();
        if (document == null || line < 0 || line >= document.lineCount()) {
            return false;
        }
        Map<Integer, DebugCapability.SourceBreakpoint> source = breakpoints.computeIfAbsent(document.file(),
                ignored -> new TreeMap<>());
        if (source.remove(line) == null) {
            source.put(line, new DebugCapability.SourceBreakpoint(document.file().toString(), line + 1));
        }
        breakpointGeneration++;
        syncBreakpoints(document.file());
        persistBreakpoints();
        return true;
    }

    /** Every breakpoint of the project, ordered by file and row, disabled ones included. */
    public synchronized List<ProjectBreakpoint> breakpointLocations() {
        ensureSession();
        List<ProjectBreakpoint> locations = new ArrayList<>();
        breakpoints.forEach((file, points) -> points.forEach((row, point) ->
                locations.add(new ProjectBreakpoint(file, row, point))));
        locations.sort(Comparator.comparing((ProjectBreakpoint location) -> location.file().toString())
                .thenComparingInt(ProjectBreakpoint::row));
        return List.copyOf(locations);
    }

    /** Removes the breakpoint on the row; the gutter, the store and an active session follow the same set. */
    public synchronized boolean removeBreakpoint(Path file, int row) {
        Map<Integer, DebugCapability.SourceBreakpoint> source = breakpoints.get(file);
        if (source == null || source.remove(row) == null) {
            return false;
        }
        breakpointGeneration++;
        syncBreakpoints(file);
        persistBreakpoints();
        status = "Breakpoint removed";
        return true;
    }

    /** Enables or disables the breakpoint on the row; a disabled one is kept, drawn dimmed and never sent. */
    public synchronized boolean setBreakpointEnabled(Path file, int row, boolean enabled) {
        Map<Integer, DebugCapability.SourceBreakpoint> source = breakpoints.get(file);
        DebugCapability.SourceBreakpoint point = source == null ? null : source.get(row);
        if (point == null) {
            return false;
        }
        source.put(row, enabled
                ? point.withEnabled(true).withOutcome(DebugCapability.BreakpointState.PENDING, "", null, point.sourcePath())
                : point.withEnabled(false));
        breakpointGeneration++;
        syncBreakpoints(file);
        persistBreakpoints();
        status = enabled ? "Breakpoint enabled" : "Breakpoint disabled";
        return true;
    }

    /** Removes every breakpoint of the project and returns how many there were. */
    public synchronized int removeAllBreakpoints() {
        int removed = breakpoints.values().stream().mapToInt(Map::size).sum();
        if (removed == 0) {
            return 0;
        }
        List<Path> files = List.copyOf(breakpoints.keySet());
        for (Path file : files) {
            breakpoints.put(file, new TreeMap<>());
        }
        breakpointGeneration++;
        files.forEach(this::syncBreakpoints);
        persistBreakpoints();
        status = "Removed " + removed + (removed == 1 ? " breakpoint" : " breakpoints");
        return removed;
    }

    public synchronized boolean toggleBreakpointAtCaret() {
        EditorDocument document = document();
        return document != null && toggleBreakpoint(document.row());
    }

    /** The bookmarks of the project, ordered by file and line, for the Bookmarks popup. */
    public synchronized List<Bookmark> bookmarks() {
        ensureSession();
        return allBookmarks().stream()
                .sorted(Comparator.comparing((Bookmark bookmark) -> bookmark.file().toString())
                        .thenComparingInt(Bookmark::line))
                .toList();
    }

    synchronized Optional<Bookmark> bookmarkAt(Path file, int line) {
        NavigableMap<Integer, Bookmark> source = bookmarks.get(file);
        return source == null ? Optional.empty() : Optional.ofNullable(source.get(line));
    }

    /**
     * Toggles the bookmark on the caret line. With a mnemonic, a new bookmark takes the first free digit or capital
     * letter, an existing one without a mnemonic takes one, and a bookmark that has one is removed.
     */
    public synchronized void toggleBookmarkAtCaret(boolean withMnemonic) {
        ensureSession();
        EditorDocument document = document();
        if (document == null) {
            status = "Open a project file to toggle a bookmark";
            return;
        }
        Path file = document.file();
        int line = document.row();
        Optional<Bookmark> existing = bookmarkAt(file, line);
        if (existing.isPresent() && (!withMnemonic || existing.get().hasMnemonic())) {
            removeBookmarkAt(file, line);
            status = "Bookmark removed from line " + (line + 1);
        } else {
            String mnemonic = withMnemonic ? freeMnemonic() : "";
            if (withMnemonic && mnemonic.isEmpty()) {
                status = "Every bookmark mnemonic is in use";
                return;
            }
            putBookmark(new Bookmark(file, line, mnemonic, existing.map(Bookmark::description).orElse("")));
            status = "Bookmark " + (mnemonic.isEmpty() ? "" : mnemonic + " ") + "added at line " + (line + 1);
        }
        persistBookmarks();
    }

    public synchronized void removeBookmark(Path file, int line) {
        removeBookmarkAt(file, line);
        persistBookmarks();
        status = "Bookmark removed";
    }

    public synchronized void describeBookmark(Path file, int line, String description) {
        Optional<Bookmark> existing = bookmarkAt(file, line);
        if (existing.isPresent()) {
            putBookmark(new Bookmark(file, line, existing.get().mnemonic(), description));
            persistBookmarks();
            status = "Bookmark description saved";
        }
    }

    private void shiftBookmarks(Path file, LineShift shift) {
        NavigableMap<Integer, Bookmark> source = bookmarks.get(file);
        if (source == null) {
            return;
        }
        NavigableMap<Integer, Bookmark> moved = BookmarkStore.shifted(source, shift);
        if (moved.equals(source)) {
            return;
        }
        if (moved.isEmpty()) {
            bookmarks.remove(file);
        } else {
            bookmarks.put(file, moved);
        }
        persistBookmarks();
    }

    private void putBookmark(Bookmark bookmark) {
        bookmarks.computeIfAbsent(bookmark.file(), ignored -> new TreeMap<>()).put(bookmark.line(), bookmark);
    }

    private void replaceBookmarks(Path file, NavigableMap<Integer, Bookmark> replacement) {
        if (bookmarks.getOrDefault(file, new TreeMap<>()).equals(replacement)) {
            return;
        }
        if (replacement.isEmpty()) {
            bookmarks.remove(file);
        } else {
            bookmarks.put(file, new TreeMap<>(replacement));
        }
        persistBookmarks();
    }

    private void removeBookmarkAt(Path file, int line) {
        NavigableMap<Integer, Bookmark> source = bookmarks.get(file);
        if (source != null) {
            source.remove(line);
            if (source.isEmpty()) {
                bookmarks.remove(file);
            }
        }
    }

    private String freeMnemonic() {
        Set<String> used = allBookmarks().stream().map(Bookmark::mnemonic).collect(Collectors.toSet());
        return Bookmark.MNEMONICS.chars().mapToObj(code -> String.valueOf((char) code))
                .filter(mnemonic -> !used.contains(mnemonic)).findFirst().orElse("");
    }

    private List<Bookmark> allBookmarks() {
        return bookmarks.values().stream().flatMap(source -> source.values().stream()).toList();
    }

    private void persistBookmarks() {
        if (bookmarkStore == null) {
            return;
        }
        try {
            bookmarkStore.save(project, allBookmarks());
        } catch (IOException failure) {
            status = "Cannot persist bookmarks: " + failure.getMessage();
        }
    }

    private void syncBreakpoints(Path file) {
        if (capabilities == null) {
            markBreakpointsPending(file, "Debug provider unavailable");
            return;
        }
        try {
            if (!capabilities.isResolvable()) {
                markBreakpointsPending(file, "Debug provider unavailable");
                return;
            }
        } catch (RuntimeException failure) {
            markBreakpointsPending(file, failure.getMessage() == null
                    ? "Debug provider unavailable" : failure.getMessage());
            return;
        }
        Object lock = breakpointSyncLocks.computeIfAbsent(file, ignored -> new Object());
        Thread.ofVirtual().name("vintelli-breakpoint-sync").start(() -> {
            synchronized (lock) {
                try {
                    CapabilitySelection<DebugCapability> selected = capabilities.get().debug();
                    if (selected instanceof CapabilitySelection.Unavailable<DebugCapability> unavailable) {
                        markBreakpointsPending(file, unavailable.reason());
                        return;
                    }
                    if (!(selected instanceof CapabilitySelection.Selected<DebugCapability> available)) {
                        markBreakpointsPending(file, "Debug provider unavailable");
                        return;
                    }
                    List<DebugCapability.SourceBreakpoint> requested;
                    synchronized (BuiltinEditor.this) {
                        requested = breakpoints.getOrDefault(file, Map.of()).values().stream()
                                .filter(DebugCapability.SourceBreakpoint::enabled)
                                .sorted(Comparator.comparingInt(DebugCapability.SourceBreakpoint::line)).toList();
                    }
                    CapabilityResult<List<DebugCapability.SourceBreakpoint>> result = available.provider()
                            .setBreakpoints(file.toString(), requested);
                    if (result instanceof CapabilityResult.Ok<List<DebugCapability.SourceBreakpoint>> ok) {
                        List<DebugCapability.SourceBreakpoint> applied = ok.value().stream()
                                .sorted(Comparator.comparingInt(DebugCapability.SourceBreakpoint::line)).toList();
                        synchronized (BuiltinEditor.this) {
                            Map<Integer, DebugCapability.SourceBreakpoint> current = breakpoints.getOrDefault(file, Map.of());
                            if (!sentIdentities(current).equals(identities(applied))) {
                                return;
                            }
                            breakpoints.put(file, withDisabledKept(current, applied));
                            persistBreakpoints();
                        }
                    } else {
                        markBreakpointsPending(file,
                                ((CapabilityResult.Failed<List<DebugCapability.SourceBreakpoint>>) result).failure().reason());
                    }
                } catch (RuntimeException failure) {
                    markBreakpointsPending(file, failure.getMessage() == null
                            ? "Debug provider unavailable" : failure.getMessage());
                }
            }
        });
    }

    private synchronized void markBreakpointsPending(Path file, String reason) {
        Map<Integer, DebugCapability.SourceBreakpoint> source = breakpoints.get(file);
        if (source == null || source.isEmpty()) {
            return;
        }
        Map<Integer, DebugCapability.SourceBreakpoint> pending = new TreeMap<>();
        source.forEach((line, point) -> pending.put(line, point.enabled()
                ? point.withOutcome(DebugCapability.BreakpointState.PENDING, reason, null, point.sourcePath()) : point));
        breakpoints.put(file, pending);
    }

    /**
     * The choice of which exceptions suspend the debuggee, restored from the project store on first use.
     * Uncaught exceptions are on until the user chooses otherwise.
     */
    @Override
    public synchronized DebugCapability.ExceptionBreakpoints exceptionBreakpoints() {
        if (!exceptionBreakpointsLoaded) {
            exceptionBreakpointsLoaded = true;
            if (exceptionBreakpointStore != null) {
                try {
                    exceptionBreakpoints = exceptionBreakpointStore.load(project)
                            .orElse(DebugCapability.ExceptionBreakpoints.DEFAULT);
                } catch (IOException | RuntimeException unreadable) {
                    exceptionBreakpoints = DebugCapability.ExceptionBreakpoints.DEFAULT;
                }
            }
        }
        return exceptionBreakpoints;
    }

    /**
     * Flips the caught or the uncaught choice, stores it for the project and sends it to the debug
     * provider in the background. A provider that cannot apply it is reported through {@code report}.
     *
     * @return the status message for the new choice
     */
    public synchronized String toggleExceptionBreakpoint(boolean caught, Consumer<String> report) {
        DebugCapability.ExceptionBreakpoints current = exceptionBreakpoints();
        exceptionBreakpoints = caught
                ? new DebugCapability.ExceptionBreakpoints(current.uncaught(), !current.caught())
                : new DebugCapability.ExceptionBreakpoints(!current.uncaught(), current.caught());
        if (exceptionBreakpointStore != null) {
            try {
                exceptionBreakpointStore.save(project, exceptionBreakpoints);
            } catch (IOException failure) {
                status = "Cannot persist exception breakpoints: " + failure.getMessage();
            }
        }
        syncExceptionBreakpoints(report);
        boolean enabled = caught ? exceptionBreakpoints.caught() : exceptionBreakpoints.uncaught();
        return "Break on " + (caught ? "caught" : "uncaught") + " exceptions: " + (enabled ? "on" : "off");
    }

    private void syncExceptionBreakpoints(Consumer<String> report) {
        if (capabilities == null) {
            return;
        }
        try {
            if (!capabilities.isResolvable()) {
                return;
            }
        } catch (RuntimeException unavailable) {
            return;
        }
        Thread.ofVirtual().name("vintelli-exception-breakpoint-sync").start(() -> {
            synchronized (exceptionSyncLock) {
                try {
                    if (!(capabilities.get().debug() instanceof CapabilitySelection.Selected<DebugCapability> available)) {
                        return;
                    }
                    DebugCapability.ExceptionBreakpoints requested = exceptionBreakpoints();
                    CapabilityResult<DebugCapability.ExceptionBreakpoints> result = available.provider()
                            .setExceptionBreakpoints(requested);
                    if (report != null) {
                        requested.reportOf(result).ifPresent(report);
                    }
                } catch (RuntimeException failure) {
                    if (report != null) {
                        report.accept("Exception breakpoints not applied: " + (failure.getMessage() == null
                                ? "Debug provider unavailable" : failure.getMessage()));
                    }
                }
            }
        });
    }

    private void persistBreakpoints() {
        if (breakpointStore == null) {
            return;
        }
        try {
            List<BreakpointStore.Source> sources = breakpoints.entrySet().stream()
                    .map(source -> new BreakpointStore.Source(source.getKey(),
                            source.getValue().keySet().stream().toList(),
                            detailsOf(source.getValue(), DebugCapability.SourceBreakpoint::condition),
                            detailsOf(source.getValue(), DebugCapability.SourceBreakpoint::logMessage),
                            detailsOf(source.getValue(), DebugCapability.SourceBreakpoint::hitCondition),
                            source.getValue().entrySet().stream().filter(entry -> !entry.getValue().enabled())
                                    .map(Map.Entry::getKey).collect(Collectors.toSet())))
                    .toList();
            breakpointStore.save(project, sources);
        } catch (IOException failure) {
            status = "Cannot persist breakpoints: " + failure.getMessage();
        }
    }

    @Override
    public synchronized CapabilityResult<Opened> open(OpenRequest request) {
        ensureSession();
        NavigationHistory.Place left = caretPlace();
        CapabilityResult<Opened> opened = openFile(request, true);
        if (!opened.isFailure()) {
            navigationHistory.jumped(left, caretPlace());
        }
        return opened;
    }

    /** Goes back to the place the last jump left; false when no place is left to go back to. */
    public synchronized boolean navigateBack() {
        return walkHistory(true);
    }

    /** Goes forward to the place the last Back left; false when no place is left to go forward to. */
    public synchronized boolean navigateForward() {
        return walkHistory(false);
    }

    /** Goes to the newest edit whose line the caret is not on; false when no edit is left to go to. */
    public synchronized boolean navigateLastEdit() {
        ensureSession();
        Optional<NavigationHistory.Place> target = navigationHistory.lastEdit(caretPlace(), file -> Files.isRegularFile(file));
        if (target.isEmpty()) {
            status = "No edit to go to";
            return false;
        }
        return revealPlace(target.get(), "Last edit: ");
    }

    /** The recent places, the newest first: the places a jump arrived at and the lines that were edited. */
    public synchronized List<RecentLocation> recentLocations() {
        return navigationHistory.recent().stream()
                .map(visit -> new RecentLocation(visit.place().file(), visit.place().line(), visit.changed()))
                .toList();
    }

    private boolean walkHistory(boolean back) {
        ensureSession();
        NavigationHistory.Place current = caretPlace();
        Predicate<Path> available = file -> Files.isRegularFile(file);
        Optional<NavigationHistory.Place> target = back ? navigationHistory.back(current, available)
                : navigationHistory.forward(current, available);
        if (target.isEmpty()) {
            status = back ? "No place to go back to" : "No place to go forward to";
            return false;
        }
        return revealPlace(target.get(), back ? "Back to " : "Forward to ");
    }

    private boolean revealPlace(NavigationHistory.Place place, String prefix) {
        if (openFile(new OpenRequest(place.file(), place.line()), true).isFailure()) {
            return false;
        }
        document().goTo(place.line(), place.column());
        status = prefix + project.relativize(document().file()) + ":" + (document().row() + 1);
        return true;
    }

    private NavigationHistory.Place caretPlace() {
        EditorDocument document = document();
        return document == null ? null
                : new NavigationHistory.Place(document.file(), document.row(), document.column());
    }

    private CapabilityResult<Opened> openFile(OpenRequest request, boolean persist) {
        try {
            Path root = project.toRealPath();
            Path file = (request.file().isAbsolute() ? request.file() : root.resolve(request.file())).toRealPath();
            if (!file.startsWith(root)) { return failed("The file is outside the project", file.toString()); }
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_FILE_BYTES) {
                return failed("Only regular text files up to 4 MiB can be opened", file.toString());
            }
            int existing = -1;
            for (int i = 0; i < documents.size(); i++) { if (documents.get(i).file().equals(file)) { existing = i; break; } }
            if (existing < 0) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (text.indexOf('\0') >= 0) { return failed("Binary files cannot be edited", file.toString()); }
                if (hasMixedLineEndings(text)) {
                    return failed("Files with mixed line endings cannot be edited safely", file.toString());
                }
                EditorDocument opened = new EditorDocument(file, text);
                opened.breakpoints(breakpointsOf(file));
                documents.add(opened);
                existing = documents.size() - 1;
            }
            active = existing;
            activeDiff = -1;
            cancelPointer();
            focusRequest = TEXT_AREA_ID;
            EditorDocument document = document();
            document.position(request.line(), 0);
            status = "Opened " + project.relativize(file);
            if (persist) { persist(); }
            return CapabilityResult.ok(new Opened(file, document.row()));
        } catch (IOException | RuntimeException failure) {
            return failed("Cannot open file", failure.getMessage());
        }
    }

    @Override public synchronized Optional<Path> currentFile() {
        ensureSession();
        return Optional.ofNullable(document()).map(EditorDocument::file);
    }

    @Override public synchronized Optional<EditorBridge.Opened> caretLocation() {
        ensureSession();
        return Optional.ofNullable(document()).map(document -> new EditorBridge.Opened(document.file(), document.row()));
    }

    @Override public synchronized Map<Path, List<DebugCapability.SourceBreakpoint>> sourceBreakpoints() {
        ensureSession();
        return breakpointSnapshotContents();
    }

    @Override public synchronized EditorBridge.SourceBreakpointSnapshot sourceBreakpointSnapshot() {
        ensureSession();
        return new EditorBridge.SourceBreakpointSnapshot(breakpointGeneration, breakpointSnapshotContents());
    }

    private Map<Path, List<DebugCapability.SourceBreakpoint>> breakpointSnapshotContents() {
        Map<Path, List<DebugCapability.SourceBreakpoint>> snapshot = new HashMap<>();
        breakpoints.forEach((file, points) -> snapshot.put(file, points.values().stream()
                .filter(DebugCapability.SourceBreakpoint::enabled)
                .sorted(Comparator.comparingInt(DebugCapability.SourceBreakpoint::line)).toList()));
        return Map.copyOf(snapshot);
    }

    @Override public synchronized void updateSourceBreakpoints(
            Map<Path, List<DebugCapability.SourceBreakpoint>> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        ensureSession();
        applySourceBreakpointResults(results);
    }

    @Override public synchronized boolean updateSourceBreakpoints(long generation,
            Map<Path, List<DebugCapability.SourceBreakpoint>> results) {
        ensureSession();
        if (generation != breakpointGeneration) {
            return false;
        }
        applySourceBreakpointResults(results);
        return generation == breakpointGeneration;
    }

    private void applySourceBreakpointResults(Map<Path, List<DebugCapability.SourceBreakpoint>> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        for (Map.Entry<Path, List<DebugCapability.SourceBreakpoint>> source : results.entrySet()) {
            Map<Integer, DebugCapability.SourceBreakpoint> current = breakpoints.get(source.getKey());
            if (current == null) {
                continue;
            }
            List<DebugCapability.SourceBreakpoint> applied = source.getValue().stream()
                    .sorted(Comparator.comparingInt(DebugCapability.SourceBreakpoint::line)).toList();
            if (!sentIdentities(current).equals(identities(applied))) {
                continue;
            }
            breakpoints.put(source.getKey(), withDisabledKept(current, applied));
        }
        persistBreakpoints();
    }

    public synchronized Optional<DocumentView> activeDocument() {
        ensureSession();
        EditorDocument document = document();
        return document == null ? Optional.empty() : Optional.of(new DocumentView(document.file().toString(), document.text(),
                document.row(), document.column(), document.dirty()));
    }

    public synchronized Optional<StatusBarInfo> statusBarInfo() {
        ensureSession();
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        String lineSeparator = document.lineSeparator().equals("\r\n") ? "CRLF" : "LF";
        return Optional.of(new StatusBarInfo(document.row() + 1, document.column() + 1, "UTF-8", lineSeparator,
                EditorIndent.describe(document.text()), document.readOnly()));
    }

    /**
     * The text of the open document of the file, with the edits not yet saved, or empty when the file is not open.
     */
    public synchronized Optional<String> openText(Path file) {
        ensureSession();
        Path normalized = file.toAbsolutePath().normalize();
        return documents.stream().filter(document -> document.file().equals(normalized)).findFirst()
                .map(EditorDocument::text);
    }

    /**
     * Replaces the text of the open document of the file as one undoable edit, so one undo step brings the
     * previous text back. @return false when the file is not open
     */
    public synchronized boolean replaceOpenText(Path file, String text) {
        ensureSession();
        Path normalized = file.toAbsolutePath().normalize();
        for (EditorDocument document : documents) {
            if (document.file().equals(normalized)) {
                document.replaceText(text);
                changed();
                return true;
            }
        }
        return false;
    }

    /**
     * Closes the tab of the file without asking about unsaved edits, for a file that no longer exists on disk
     * because an agent's creation of it was reverted. @return false when the file is not open
     */
    public synchronized boolean discardOpenFile(Path file) {
        ensureSession();
        Path normalized = file.toAbsolutePath().normalize();
        for (int index = 0; index < documents.size(); index++) {
            if (documents.get(index).file().equals(normalized)) {
                documents.remove(index);
                active = index < active ? active - 1 : Math.min(active, documents.size() - 1);
                if (documents.isEmpty() && !diffs.isEmpty() && activeDiff < 0) {
                    activeDiff = diffs.size() - 1;
                }
                cancelPointer();
                status = "Tab closed";
                persist();
                changed();
                return true;
            }
        }
        return false;
    }

    public synchronized List<TabView> tabs() {
        ensureSession();
        List<TabView> result = new ArrayList<>();
        for (int i = 0; i < documents.size(); i++) {
            EditorDocument document = documents.get(i);
            result.add(new TabView(project.relativize(document.file()).toString(), document.dirty(),
                    i == active && activeDiff < 0));
        }
        return List.copyOf(result);
    }

    /**
     * Publishes the version control state of the project: the status of each changed path and the {@code HEAD} text of
     * each open file, keyed by its project relative path. An empty {@code HEAD} value marks a file new in the index.
     */
    public synchronized void vcsStatus(Map<String, VersionControlCapability.State> states,
            Map<String, Optional<String>> heads) {
        vcsStates = Map.copyOf(states);
        changes.publishHeads(heads);
        observedChangeDocument = null;
        EditorDocument document = document();
        if (document != null) {
            changes.recompute(fileKey(document), document.text());
        }
    }

    public synchronized void attachVcsChanges(Consumer<Runnable> redraw) {
        changes.attachRedraw(redraw);
        agentChanges.attachRedraw(redraw);
    }

    /**
     * Publishes the files an agent wrote and nobody kept or reverted yet. {@code hunkBases} maps each file that can be
     * compared to the content before the agent's first write, empty when the file did not exist; {@code unreviewed}
     * lists every such file, so the tab keeps its marker even when its text cannot be compared.
     */
    public synchronized void publishAgentChanges(Map<Path, Optional<String>> hunkBases, Set<Path> unreviewed) {
        Map<String, Optional<String>> bases = new HashMap<>();
        hunkBases.forEach((file, base) -> bases.put(agentKey(file), base));
        agentChanges.publishHeads(bases);
        Set<String> keys = new HashSet<>();
        unreviewed.forEach(file -> keys.add(agentKey(file)));
        agentUnreviewed = Set.copyOf(keys);
        EditorDocument document = document();
        if (document != null) {
            agentChanges.recompute(agentKey(document.file()), document.text());
        }
    }

    synchronized boolean hasAgentChanges(String projectFile) {
        return agentUnreviewed.contains(agentKey(project.resolve(projectFile)));
    }

    synchronized Optional<LineHunks.Kind> agentChangeKindAt(EditorDocument document, int row) {
        List<LineHunks.Hunk> hunks = agentChanges.shown(agentKey(document.file()));
        int index = LineHunks.covering(hunks, row, document.lineCount() - 1);
        return index < 0 ? Optional.empty() : Optional.of(hunks.get(index).kind());
    }

    private static String agentKey(Path file) {
        return file.toAbsolutePath().normalize().toString();
    }

    synchronized void observeVcsChanges(EditorDocument document) {
        if (document == observedChangeDocument && textGeneration == observedChangeGeneration) {
            return;
        }
        observedChangeDocument = document;
        observedChangeGeneration = textGeneration;
        changes.observe(fileKey(document), document.text());
        agentChanges.observe(agentKey(document.file()), document.text());
    }

    synchronized Optional<VersionControlCapability.State> vcsState(String file) {
        return Optional.ofNullable(vcsStates.get(file.replace('\\', '/')));
    }

    synchronized Optional<LineHunks.Kind> vcsChangeKindAt(EditorDocument document, int row) {
        List<LineHunks.Hunk> hunks = changes.shown(fileKey(document));
        int index = LineHunks.covering(hunks, row, document.lineCount() - 1);
        return index < 0 ? Optional.empty() : Optional.of(hunks.get(index).kind());
    }

    synchronized Set<Integer> vcsChangedRows(EditorDocument document) {
        return changes.markedRows(fileKey(document), document.lineCount() - 1);
    }

    private String fileKey(EditorDocument document) {
        return project.relativize(document.file()).toString().replace('\\', '/');
    }

    /** Opens the popup of the change that covers the document row; false when the row is unchanged. */
    public synchronized boolean openChangePopupAt(int row) {
        EditorDocument document = document();
        if (document == null) {
            return false;
        }
        String file = fileKey(document);
        List<LineHunks.Hunk> hunks = changes.hunksOf(file, document.text());
        int index = LineHunks.covering(hunks, row, document.lineCount() - 1);
        if (index < 0) {
            return false;
        }
        changePopup = new VcsChangePopup.Model(file, hunks.get(index), index, hunks.size());
        return true;
    }

    synchronized boolean changePopupOpen() {
        return changePopup() != null;
    }

    /** The popup of the active file; a popup of another file closes as soon as that file is not the active one. */
    synchronized VcsChangePopup.Model changePopup() {
        EditorDocument document = document();
        if (changePopup != null && (document == null || !fileKey(document).equals(changePopup.file()))) {
            changePopup = null;
        }
        return changePopup;
    }

    public synchronized void closeChangePopup() {
        changePopup = null;
    }

    /**
     * Routes a key to the open popup. A plain letter or Escape that names one of its actions runs that action; any
     * other key, or a key with Ctrl or Alt, closes the popup and goes on to the editor.
     */
    synchronized boolean handleChangePopupKey(KeyEvent key) {
        if (changePopup() == null) {
            return false;
        }
        Optional<VcsChangePopup.Action> action = key.hasCtrl() || key.hasAlt()
                ? Optional.empty() : VcsChangePopup.actionOf(key);
        if (action.isEmpty()) {
            changePopup = null;
            return false;
        }
        changePopupAction(action.get());
        return true;
    }

    synchronized void changePopupAction(VcsChangePopup.Action action) {
        VcsChangePopup.Model model = changePopup();
        if (model == null) {
            return;
        }
        switch (action) {
            case ROLLBACK -> rollbackFromPopup(model);
            case PREVIOUS -> moveChangePopup(model, -1);
            case NEXT -> moveChangePopup(model, 1);
            case COPY -> status = clipboard.copy(String.join("\n", model.hunk().oldLines()));
            case CLOSE -> changePopup = null;
        }
    }

    private void rollbackFromPopup(VcsChangePopup.Model model) {
        changePopup = null;
        EditorDocument document = document();
        if (document == null || !fileKey(document).equals(model.file())
                || !changes.hunksOf(model.file(), document.text()).contains(model.hunk())) {
            status = "The change moved, open it from the change bar again";
            return;
        }
        revertHunk(document, model.file(), model.hunk());
    }

    private void moveChangePopup(VcsChangePopup.Model model, int step) {
        EditorDocument document = document();
        if (document == null || !fileKey(document).equals(model.file())) {
            changePopup = null;
            return;
        }
        List<LineHunks.Hunk> hunks = changes.hunksOf(model.file(), document.text());
        int last = document.lineCount() - 1;
        int index = LineHunks.neighbour(hunks, model.hunk().markRow(last), step, last);
        if (index < 0) {
            changePopup = null;
            return;
        }
        LineHunks.Hunk hunk = hunks.get(index);
        document.goTo(hunk.markRow(last), 0);
        changePopup = new VcsChangePopup.Model(model.file(), hunk, index, hunks.size());
    }

    /** Moves the caret to the next or previous change of the active file, wrapping around; false when it has none. */
    public synchronized boolean jumpToChange(int step) {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return false;
        }
        List<LineHunks.Hunk> hunks = changes.hunksOf(fileKey(document), document.text());
        int last = document.lineCount() - 1;
        int index = LineHunks.neighbour(hunks, document.row(), step, last);
        if (index < 0) {
            status = "No changes in the active file";
            return false;
        }
        document.goTo(hunks.get(index).markRow(last), 0);
        status = "Change " + (index + 1) + " of " + hunks.size();
        return true;
    }

    /** Undoes the change under the caret as one undoable edit; false when the caret is on unchanged text. */
    public synchronized boolean rollbackChangeAtCaret() {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return false;
        }
        int last = document.lineCount() - 1;
        String agentFile = agentKey(document.file());
        List<LineHunks.Hunk> agentHunks = agentChanges.hunksOf(agentFile, document.text());
        int agentIndex = LineHunks.covering(agentHunks, document.row(), last);
        if (agentIndex >= 0) {
            revertHunk(document, agentFile, agentHunks.get(agentIndex), agentChanges,
                    "Rolled back the agent change at line ");
            return true;
        }
        String file = fileKey(document);
        List<LineHunks.Hunk> hunks = changes.hunksOf(file, document.text());
        int index = LineHunks.covering(hunks, document.row(), last);
        if (index < 0) {
            status = "No change at the caret";
            return false;
        }
        revertHunk(document, file, hunks.get(index), changes, "Rolled back the change at line ");
        return true;
    }

    private void revertHunk(EditorDocument document, String file, LineHunks.Hunk hunk) {
        revertHunk(document, file, hunk, changes, "Rolled back the change at line ");
    }

    private void revertHunk(EditorDocument document, String file, LineHunks.Hunk hunk, VcsChanges source,
            String message) {
        String reverted = LineHunks.revert(document.text(), hunk);
        int caretRow = Math.min(hunk.firstRow(), LineHunks.lines(reverted).size() - 1);
        document.replaceText(reverted, caretRow, 0);
        changed();
        source.recompute(file, reverted);
        status = message + (hunk.firstRow() + 1);
    }

    /** Registers who is told about every file this editor writes; the listener returns quickly. */
    public void onSaved(Consumer<Path> listener) {
        savedListener = listener;
    }

    public synchronized CapabilityResult<Boolean> save() {
        if (document() == null) { return failed("No file is open", ""); }
        CapabilityResult<Boolean> result = saveDocument(document());
        if (!result.isFailure()) {
            status = "Saved " + project.relativize(document().file());
            persist();
        }
        return result;
    }

    private CapabilityResult<Boolean> saveDocument(EditorDocument target) {
        try {
            Path file = target.file();
            Path root = project.toRealPath();
            if (!file.normalize().startsWith(root) || !file.getParent().toRealPath().startsWith(root)
                    || (Files.exists(file) && !file.toRealPath().startsWith(root))) {
                return failed("The file is outside the project", file.toString());
            }
            target.save();
            savedListener.accept(file);
            return CapabilityResult.ok(true);
        } catch (IOException failure) { return failed("Cannot save file", failure.getMessage()); }
    }

    public synchronized int unsavedFileCount() {
        ensureSession();
        return (int) documents.stream().filter(EditorDocument::dirty).count();
    }

    public synchronized boolean hasActiveSelection() {
        EditorDocument current = document();
        return current != null && current.hasSelection();
    }

    public synchronized int saveUnsaved() {
        ensureSession();
        int failures = 0;
        for (EditorDocument document : documents) {
            if (document.dirty() && saveDocument(document).isFailure()) {
                failures++;
            }
        }
        persist();
        return failures;
    }

    public synchronized void discardUnsaved() {
        ensureSession();
        EditorDocument current = document();
        documents.removeIf(EditorDocument::dirty);
        if (current != null && documents.contains(current)) {
            active = documents.indexOf(current);
        } else {
            active = Math.min(active, documents.size() - 1);
        }
        if (documents.isEmpty() && !diffs.isEmpty()) {
            activeDiff = diffs.size() - 1;
        }
        cancelPointer();
        persist();
    }

    public synchronized boolean undo() { boolean changed = document() != null && document().undo(); if (changed) { changed(); } return changed; }
    public synchronized boolean redo() { boolean changed = document() != null && document().redo(); if (changed) { changed(); } return changed; }
    public synchronized void openFind() {
        ensureSession();
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return;
        }
        element.openFind(document);
        focusRequest = TEXT_AREA_ID;
        status = "Find: type to search, Enter or F3 for next, Shift+Enter for previous, Escape closes";
    }
    public synchronized void closeFind() {
        element.closeFind();
        focusRequest = document() == null ? null : TEXT_AREA_ID;
        status = "Find closed";
    }
    public synchronized boolean findOpen() { return element.findOpenOn(document()); }
    public synchronized boolean findNext(String query) {
        boolean found = document() != null && document().find(query);
        status = found ? "Found: " + query : "No match: " + query;
        return found;
    }
    public synchronized void insert(String text) {
        if (document() == null) { return; }
        document().mutate(() -> {
            document().unfoldForEdit();
            document().state().insert(text.replace("\r\n", "\n"));
        });
        changed();
    }
    /**
     * Keymap the editor reads its copy, cut and paste chords from. The shell binds its
     * keymap here; without a binding the default profile applies.
     */
    public void bindKeymap(Supplier<Keymap> bound) {
        keymap = bound;
    }

    Keymap keymap() {
        return keymap == null ? DEFAULT_KEYMAP : keymap.get();
    }

    public synchronized void copySelection() {
        EditorDocument document = document();
        if (document == null || !document.hasSelection()) {
            status = "No selection to copy";
            return;
        }
        status = clipboard.copy(document.selectedText());
    }

    public synchronized void cutSelection() {
        EditorDocument document = document();
        if (document == null || !document.hasSelection()) {
            status = "No selection to cut";
            return;
        }
        status = clipboard.copy(document.selectedText());
        document.replaceSelection("");
        changed();
    }

    public synchronized void pasteClipboard() {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return;
        }
        Optional<EditorClipboard.Paste> paste = clipboard.paste();
        if (paste.isEmpty() || paste.get().text().isEmpty()) {
            status = "Nothing to paste";
            return;
        }
        document.replaceSelection(paste.get().text().replace("\r\n", "\n").replace('\r', '\n'));
        changed();
        status = "Pasted from " + paste.get().origin();
    }

    public synchronized void duplicateLine() {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return;
        }
        document.duplicateLine();
        changed();
        status = "Line duplicated";
    }

    /** Moves the caret to a one based line and column, clamped to the document; false when no file is open. */
    public synchronized boolean goToLine(int line, int column) {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return false;
        }
        NavigationHistory.Place left = caretPlace();
        document.goTo(line - 1, column - 1);
        navigationHistory.jumped(left, caretPlace());
        status = "Line " + (document.row() + 1) + ", column " + (document.column() + 1);
        return true;
    }

    public synchronized void selectAll() {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return;
        }
        document.selectAll();
        changed();
        status = "All text selected";
    }

    /**
     * Where Extend Selection asks the language server for the ranges that enclose the caret; empty when the walk
     * already holds its ranges.
     */
    public synchronized Optional<SelectionSpot> selectionSpotForExpansion() {
        EditorDocument document = document();
        if (document == null || !document.expansionNeedsRanges()) {
            return Optional.empty();
        }
        return Optional.of(new SelectionSpot(document.file(), document.row(), document.column()));
    }

    /**
     * Extend Selection: selects the next range outward. The ranges the language server gave for the caret are
     * innermost first; without them the word, brackets, line and document of the fallback apply.
     */
    public synchronized boolean extendSelection(List<SelectionCursor> enclosing) {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return false;
        }
        if (!document.expandSelection(enclosing)) {
            status = "Nothing left to select";
            return false;
        }
        changed();
        status = "Selection extended";
        return true;
    }

    /** Shrink Selection: restores the selection that the last Extend Selection step replaced. */
    public synchronized boolean shrinkSelection() {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return false;
        }
        if (!document.shrinkSelection()) {
            status = "Nothing to shrink";
            return false;
        }
        changed();
        status = "Selection shrunk";
        return true;
    }

    public synchronized boolean toggleImportFold() {
        EditorDocument document = document();
        boolean toggled = document != null && document.toggleImportFold();
        status = document == null ? "No file is open" : !toggled ? "No import block to fold"
                : document.importsFolded() ? "Imports folded" : "Imports expanded";
        return toggled;
    }

    /** Folds the innermost open region around the caret. */
    public synchronized boolean fold() {
        return foldCommand(EditorDocument::foldAtCaret, "Folded", "Nothing to fold at the caret");
    }

    public synchronized boolean unfold() {
        return foldCommand(EditorDocument::unfoldAtCaret, "Unfolded", "Nothing to unfold at the caret");
    }

    public synchronized boolean foldAll() {
        return foldCommand(EditorDocument::foldAll, "All regions folded", "Nothing to fold");
    }

    public synchronized boolean unfoldAll() {
        return foldCommand(EditorDocument::unfoldAll, "All regions unfolded", "Nothing to unfold");
    }

    private boolean foldCommand(Predicate<EditorDocument> command, String done, String nothing) {
        EditorDocument document = document();
        if (document == null) {
            status = "No file is open";
            return false;
        }
        boolean changed = command.test(document);
        status = changed ? done : nothing;
        if (changed) {
            changed();
        }
        return changed;
    }

    public synchronized void nextTab() { selectTab(selectedTab() + 1); }
    public synchronized void previousTab() { selectTab(selectedTab() - 1); }

    /**
     * Selects a tab of the tab bar: the documents come first, then the diff tabs.
     */
    public synchronized void selectTab(int index) {
        int total = documents.size() + diffs.size();
        if (total == 0) { return; }
        int target = Math.floorMod(index, total);
        NavigationHistory.Place left = caretPlace();
        if (target < documents.size()) {
            active = target;
            activeDiff = -1;
            navigationHistory.jumped(left, caretPlace());
        } else {
            activeDiff = target - documents.size();
        }
        cancelPointer();
        persist();
    }

    /** The index of the selected tab in the tab bar, where the diff tabs follow the documents. */
    synchronized int selectedTab() {
        return activeDiff >= 0 ? documents.size() + activeDiff : active;
    }

    /** True while a document or a diff tab is selected. */
    public synchronized boolean hasOpenTab() {
        ensureSession();
        return document() != null || activeDiff >= 0;
    }

    /** The path of the selected document, or the title of the selected diff tab. */
    public synchronized String activeTabLabel() {
        ensureSession();
        DiffTab diff = activeDiffTab();
        if (diff != null) {
            return diff.title(icons().mode() == IconMode.ASCII);
        }
        return document() == null ? "" : document().file().toString();
    }

    /**
     * Opens, or refreshes when it is already open, the read-only diff tab of {@code file} between its
     * {@code HEAD} content and its working content, and moves the cursor to the first change. An empty
     * side is an added or a deleted file.
     */
    public synchronized void openDiff(Path file, Optional<String> head, Optional<String> working) {
        openDiff(file, head, working, "HEAD");
    }

    /** Opens the diff tab of {@code file} with {@code base} as the name of its left side, such as {@code Before agent}. */
    public synchronized void openDiff(Path file, Optional<String> head, Optional<String> working, String base) {
        ensureSession();
        Path absolute = resolvedFile(file);
        DiffTab tab = new DiffTab(absolute, DiffModel.of(head, working, absolute.getFileName().toString()), base);
        int existing = -1;
        for (int i = 0; i < diffs.size(); i++) {
            if (diffs.get(i).file().equals(absolute)) { existing = i; break; }
        }
        if (existing < 0) {
            diffs.add(tab);
            existing = diffs.size() - 1;
        } else {
            diffs.set(existing, tab);
        }
        activeDiff = existing;
        cancelPointer();
        focusRequest = DIFF_ID;
        int changes = tab.model().hunks().size();
        status = changes == 0 ? "No differences in " + project.relativize(absolute)
                : project.relativize(absolute) + ": " + changes + (changes == 1 ? " difference" : " differences");
    }

    synchronized DiffTab activeDiffTab() { return activeDiff < 0 ? null : diffs.get(activeDiff); }

    synchronized List<DiffTab> diffTabs() { return List.copyOf(diffs); }

    public synchronized boolean diffSelected() { return activeDiffTab() != null; }

    /** Moves the cursor of the selected diff to the next or the previous change, as F7 and Shift+F7 do. */
    public synchronized boolean diffHunk(boolean next) {
        DiffTab tab = activeDiffTab();
        if (tab == null) {
            status = "Open a diff first";
            return false;
        }
        boolean moved = next ? tab.nextHunk() : tab.previousHunk();
        int total = tab.model().hunks().size();
        if (total == 0) {
            status = "No differences";
        } else if (moved) {
            status = "Difference " + tab.currentHunk() + " of " + total;
        } else {
            status = next ? "No next difference" : "No previous difference";
        }
        return moved;
    }

    /** Switches the selected diff between the side by side and the unified layout. */
    public synchronized boolean toggleDiffLayout() {
        DiffTab tab = activeDiffTab();
        if (tab == null) {
            status = "Open a diff first";
            return false;
        }
        tab.toggleUnified();
        status = tab.unified() ? "Unified diff" : "Side by side diff";
        return true;
    }

    /** Opens the working file of the selected diff at the line under its cursor, as Enter does. */
    public synchronized boolean openDiffLine() {
        DiffTab tab = activeDiffTab();
        if (tab == null) {
            return false;
        }
        OptionalInt line = tab.workingLine();
        if (line.isEmpty()) {
            status = "The working file of " + project.relativize(tab.file()) + " was deleted";
            return false;
        }
        CapabilityResult<Opened> opened = openFile(new OpenRequest(tab.file(), line.getAsInt() - 1), true);
        return opened instanceof CapabilityResult.Ok<Opened>;
    }

    public synchronized CloseResult closeActive() {
        if (activeDiff >= 0) {
            diffs.remove(activeDiff);
            activeDiff = diffs.isEmpty() || !documents.isEmpty() ? -1 : Math.min(activeDiff, diffs.size() - 1);
            cancelPointer();
            focusRequest = document() != null ? TEXT_AREA_ID : activeDiff >= 0 ? DIFF_ID : null;
            status = "Tab closed";
            return CloseResult.CLOSED;
        }
        if (document() == null) { return CloseResult.EMPTY; }
        if (document().dirty()) {
            pendingClose = document().file();
            focusRequest = "editor-close-confirmation";
            status = "Discard unsaved changes to " + project.relativize(pendingClose) + "? [y/N]";
            return CloseResult.CONFIRM_REQUIRED;
        }
        removeActive();
        return CloseResult.CLOSED;
    }

    /** Closes the tab at {@code index} without changing the selection unless it was the selected tab. */
    public synchronized CloseResult closeTab(int index) {
        if (index < 0 || index >= documents.size() + diffs.size()) {
            return CloseResult.EMPTY;
        }
        if (index == selectedTab()) {
            return closeActive();
        }
        if (index < documents.size()) {
            EditorDocument target = documents.get(index);
            if (target.dirty()) {
                pendingClose = target.file();
                focusRequest = "editor-close-confirmation";
                status = "Discard unsaved changes to " + project.relativize(pendingClose) + "? [y/N]";
                return CloseResult.CONFIRM_REQUIRED;
            }
            documents.remove(index);
            if (index < active) {
                active--;
            }
            cancelPointer();
            status = "Tab closed";
            persist();
            return CloseResult.CLOSED;
        }
        int diffIndex = index - documents.size();
        diffs.remove(diffIndex);
        if (activeDiff >= 0 && diffIndex < activeDiff) {
            activeDiff--;
        }
        cancelPointer();
        status = "Tab closed";
        return CloseResult.CLOSED;
    }

    public synchronized boolean closeConfirmationPending() { return pendingClose != null; }
    public synchronized void confirmClose(boolean discard) {
        Path closing = pendingClose;
        pendingClose = null;
        if (!discard || closing == null) {
            status = "Close cancelled";
            focusRequest = document() == null ? null : TEXT_AREA_ID;
            return;
        }
        boolean found = false;
        for (int i = 0; i < documents.size(); i++) {
            if (documents.get(i).file().equals(closing)) {
                if (activeDiff < 0 && i == active) {
                    removeActive();
                } else {
                    documents.remove(i);
                    if (i < active) {
                        active--;
                    }
                    cancelPointer();
                    focusRequest = document() != null ? TEXT_AREA_ID : activeDiff >= 0 ? DIFF_ID : null;
                    status = "Tab closed";
                    persist();
                }
                found = true;
                break;
            }
        }
        if (!found) {
            status = "Tab already closed";
            focusRequest = document() == null ? null : TEXT_AREA_ID;
        }
    }

    private void removeActive() {
        documents.remove(active);
        active = Math.min(active, documents.size() - 1);
        if (documents.isEmpty() && !diffs.isEmpty()) {
            activeDiff = diffs.size() - 1;
        }
        cancelPointer();
        focusRequest = document() != null ? TEXT_AREA_ID : activeDiff >= 0 ? DIFF_ID : null;
        status = "Tab closed";
        persist();
    }

    /**
     * Replaces the problems of every open document with the ones in {@code diagnostics} that name its file, so a
     * document the list does not name is cleared. The list is the complete picture of the open files, as the
     * Problems window refresh produces it.
     */
    public synchronized void setDiagnostics(List<Diagnostic> diagnostics) {
        Map<Path, List<Diagnostic>> byFile = new HashMap<>();
        for (Diagnostic diagnostic : diagnostics) {
            byFile.computeIfAbsent(resolvedFile(diagnostic.filePath()), ignored -> new ArrayList<>()).add(diagnostic);
        }
        for (EditorDocument document : documents) {
            document.reported(byFile.getOrDefault(document.file(), List.of()));
        }
    }

    /** Drops the problems of every open document and forgets that they were analysed: no provider answered. */
    public synchronized void diagnosticsUnavailable() {
        for (EditorDocument document : documents) {
            document.unreported();
        }
    }

    private Path resolvedFile(Path file) {
        Path path = file.isAbsolute() ? file : project.resolve(file);
        try {
            return path.toRealPath();
        } catch (IOException unavailable) {
            return path.toAbsolutePath().normalize();
        }
    }

    public synchronized boolean jumpToDiagnostic(int index) {
        if (document() == null || index < 0 || index >= document().diagnostics().size()) { return false; }
        Diagnostic diagnostic = document().diagnostics().get(index);
        NavigationHistory.Place left = caretPlace();
        document().position(diagnostic.startLine(), diagnostic.startColumn());
        navigationHistory.jumped(left, caretPlace());
        status = diagnostic.severity() + ": " + diagnostic.message();
        return true;
    }

    public synchronized List<Diagnostic> diagnostics() { return document() == null ? List.of() : document().diagnostics(); }

    /**
     * The quick fix request of the active document: its selection, or the caret when nothing is selected, and
     * the diagnostics that overlap the rows of that range. Empty when no file is open.
     */
    public synchronized Optional<QuickFixRequest> quickFixRequest() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        SelectionCursor selection = document.selection();
        SourceRange range = new SourceRange(selection.startRow(), selection.startCol(), selection.endRow(),
                selection.endCol());
        List<Diagnostic> overlapping = document.diagnostics().stream()
                .filter(problem -> problem.startLine() <= range.endLine() && problem.endLine() >= range.startLine())
                .toList();
        return Optional.of(new QuickFixRequest(document.file(), range, overlapping));
    }

    /**
     * Applies the edit of a quick fix to the document the request was made for, as one undoable step that
     * marks the document dirty. A document that changed since the request, or an edit the applier cannot
     * apply, leaves the text untouched and says why.
     */
    public synchronized WorkspaceEditApplier.Result applyQuickFix(QuickFixRequest request, WorkspaceEdit edit) {
        EditorDocument document = document();
        if (document == null) {
            return new WorkspaceEditApplier.Rejected("no file is open");
        }
        if (!document.file().equals(request.file())) {
            return new WorkspaceEditApplier.Rejected("the active file changed since the quick fix was asked for");
        }
        WorkspaceEditApplier.Result result = WorkspaceEditApplier.apply(document, edit);
        if (result instanceof WorkspaceEditApplier.Applied) {
            changed();
        }
        return result;
    }

    /**
     * The active file as an agent context attachment: the selected lines with the selected text when something is
     * selected, otherwise the whole file with its buffer text, so unsaved edits reach the agent. A selection that
     * ends at the start of a row does not include that row. Empty when no file is open.
     */
    public synchronized Optional<ContextAttachment> agentContextAttachment() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        SelectionCursor selection = document.selection();
        if (selection.isEmpty()) {
            return Optional.of(ContextAttachment.wholeFile(document.file(), document.text()));
        }
        boolean endsAtRowStart = selection.endCol() == 0 && selection.endRow() > selection.startRow();
        int lastRow = endsAtRowStart ? selection.endRow() : selection.endRow() + 1;
        return Optional.of(ContextAttachment.lines(document.file(), selection.startRow() + 1, lastRow,
                document.selectedText()));
    }

    /**
     * The file, the text and the selection of the active document, the state a formatting or organize imports
     * request is made for. Empty when no file is open.
     */
    public synchronized Optional<FormatSite> formatSite() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        SelectionCursor selection = document.selection();
        SourceRange range = selection.isEmpty() ? null
                : new SourceRange(selection.startRow(), selection.startCol(), selection.endRow(), selection.endCol());
        return Optional.of(new FormatSite(document.file(), document.text(), range));
    }

    /**
     * Applies the edits a formatting or organize imports request returned, as one undoable step that marks the
     * document dirty and keeps the caret on its code line. The document must still hold the text the request was
     * made for; otherwise the answer is stale and the text stays untouched.
     */
    public synchronized WorkspaceEditApplier.Result applyFormatting(FormatSite asked, WorkspaceEdit edit) {
        EditorDocument document = document();
        if (document == null) {
            return new WorkspaceEditApplier.Rejected("no file is open");
        }
        if (!document.file().equals(asked.file())) {
            return new WorkspaceEditApplier.Rejected("the active file changed while the server worked on it");
        }
        if (!document.text().equals(asked.text())) {
            return new WorkspaceEditApplier.Rejected("the text changed while the server worked on it");
        }
        WorkspaceEditApplier.Result result = WorkspaceEditApplier.applyKeepingLine(document, edit);
        if (result instanceof WorkspaceEditApplier.Applied applied && applied.editCount() > 0) {
            changed();
        }
        return result;
    }

    /**
     * The rename request of the active document: its path, text, caret and the identifier under the caret. Empty
     * when no file is open.
     */
    public synchronized Optional<RenameSite> renameSite() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        return Optional.of(RenameSite.at(document.file(), document.text(), document.row(), document.column()));
    }

    /**
     * Applies the edit of a rename to every document it touches, as one undoable step per document. A file that is
     * not open is opened and marked dirty, so the user reviews it before saving. Every document is checked before
     * any of them changes: an edit with a file rename, a range the document does not have or a file the editor
     * cannot read leaves all documents untouched.
     *
     * @return the number of text edits applied, or a rejection with the reason, the documents are unchanged then
     */
    public synchronized WorkspaceEditApplier.Result applyRename(WorkspaceEdit edit) {
        String unsupported = WorkspaceEditApplier.unsupportedRefusal(edit);
        if (unsupported != null) {
            return new WorkspaceEditApplier.Rejected(unsupported + "; nothing was changed");
        }
        Map<Path, List<TextEdit>> byFile = new LinkedHashMap<>();
        for (DocumentEdit documentEdit : edit.documents()) {
            byFile.computeIfAbsent(documentEdit.file().toAbsolutePath().normalize(), file -> new ArrayList<>())
                    .addAll(documentEdit.edits());
        }
        List<PlannedDocument> planned = new ArrayList<>();
        for (Map.Entry<Path, List<TextEdit>> change : byFile.entrySet()) {
            try {
                planned.add(planRename(change.getKey(), change.getValue()));
            } catch (IOException | IllegalArgumentException refused) {
                return new WorkspaceEditApplier.Rejected(refused.getMessage() + "; nothing was changed");
            }
        }
        int occurrences = 0;
        for (PlannedDocument plan : planned) {
            occurrences += plan.edits();
            if (plan.document().text().equals(plan.text())) {
                continue;
            }
            plan.document().replaceText(plan.text());
            if (!plan.open()) {
                documents.add(plan.document());
            }
        }
        if (occurrences > 0) {
            changed();
        }
        return new WorkspaceEditApplier.Applied(occurrences);
    }

    private PlannedDocument planRename(Path file, List<TextEdit> edits) throws IOException {
        EditorDocument open = openDocumentAt(file);
        EditorDocument document = open != null ? open : unopenedDocument(file);
        String text = WorkspaceEditApplier.applyTo(document.text(), edits);
        return new PlannedDocument(document, open != null, text, edits.size());
    }

    private EditorDocument openDocumentAt(Path file) {
        for (EditorDocument document : documents) {
            if (document.file().toAbsolutePath().normalize().equals(file)) {
                return document;
            }
        }
        return null;
    }

    private EditorDocument unopenedDocument(Path file) throws IOException {
        if (!file.startsWith(project)) {
            throw new IOException("the rename changes '" + file + "', which is outside the project");
        }
        if (!Files.isRegularFile(file) || Files.size(file) > MAX_FILE_BYTES) {
            throw new IOException("the rename changes '" + project.relativize(file)
                    + "', which is not a regular text file of up to 4 MiB");
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.indexOf('\0') >= 0) {
            throw new IOException("the rename changes the binary file '" + project.relativize(file) + "'");
        }
        if (hasMixedLineEndings(text)) {
            throw new IOException("the rename changes '" + project.relativize(file)
                    + "', which has mixed line endings and cannot be edited safely");
        }
        EditorDocument document = new EditorDocument(file, text);
        document.breakpoints(breakpointsOf(file));
        return document;
    }

    private record PlannedDocument(EditorDocument document, boolean open, String text, int edits) {
    }

    /**
     * The text and caret of the active document, the state a completion request is made for. Empty when no
     * file is open.
     */
    public synchronized Optional<CompletionSite> completionSite() {
        EditorDocument document = document();
        if (document == null) {
            return Optional.empty();
        }
        return Optional.of(new CompletionSite(document.file(), document.text(), document.row(), document.column()));
    }

    /**
     * Applies a completion as one undoable step that marks the document dirty: the insert and the additional edits
     * the suggestion carries, such as an import. The caret goes into the insert, after the lines the additional
     * edits added above it.
     *
     * @param edit the insert, its range in the document the completion was asked for
     * @param additional the edits that go with the insert, none of them overlapping the insert or each other
     * @param caretOffset characters into the insert where the caret goes
     * @return the reason the insert was refused, empty when it was applied
     */
    public synchronized Optional<String> applyCompletion(Path file, Replacement edit, List<Replacement> additional,
            int caretOffset) {
        EditorDocument document = document();
        if (document == null) {
            return Optional.of("no file is open");
        }
        if (!document.file().equals(file)) {
            return Optional.of("the active file changed since the completion was asked for");
        }
        List<Replacement> all = Stream.concat(Stream.of(edit), additional.stream()).toList();
        String[] lines = document.text().split("\n", -1);
        if (!all.stream().allMatch(change -> inside(document, lines, change))) {
            return Optional.of("the completion range is outside the document");
        }
        if (overlapping(all)) {
            return Optional.of("the completion edits overlap");
        }
        document.replaceRanges(edit, additional, caretOffset);
        changed();
        return Optional.empty();
    }

    private static boolean inside(EditorDocument document, String[] lines, Replacement change) {
        return !precedes(change.endLine(), change.endColumn(), change.startLine(), change.startColumn())
                && inside(document, lines, change.startLine(), change.startColumn())
                && inside(document, lines, change.endLine(), change.endColumn());
    }

    private static boolean inside(EditorDocument document, String[] lines, int row, int column) {
        return row >= 0 && row < document.lineCount() && column >= 0 && column <= lines[row].length();
    }

    /**
     * @return whether two of the changes start at the same position or one starts before another one ends
     */
    private static boolean overlapping(List<Replacement> changes) {
        List<Replacement> ordered = changes.stream()
                .sorted(Comparator.comparingInt(Replacement::startLine).thenComparingInt(Replacement::startColumn))
                .toList();
        for (int index = 1; index < ordered.size(); index++) {
            Replacement previous = ordered.get(index - 1);
            Replacement next = ordered.get(index);
            if (next.startLine() == previous.startLine() && next.startColumn() == previous.startColumn()
                    || precedes(next.startLine(), next.startColumn(), previous.endLine(), previous.endColumn())) {
                return true;
            }
        }
        return false;
    }

    private static boolean precedes(int line, int column, int otherLine, int otherColumn) {
        return line < otherLine || line == otherLine && column < otherColumn;
    }

    /**
     * Connects the completion popup of the shell. While the popup is open the editor leaves its navigation keys to
     * the shell, and every change of the text reaches the popup so it can narrow or close.
     */
    public synchronized void attachCompletion(CompletionController controller) {
        completion = controller;
    }

    synchronized boolean completionTakesKey(KeyEvent key) {
        return completion != null && (completion.takesKey(key) || keymap().matches(key, KeyActions.COMPLETION));
    }

    /**
     * Connects the quick documentation popup of the shell. While the popup is open the editor leaves the keys the
     * popup takes to the shell, and a key the editor handles closes the popup, so the popup never describes text the
     * key has just changed.
     */
    public synchronized void attachQuickDocumentation(QuickDocumentationController controller) {
        quickDocumentation = controller;
    }

    /**
     * Connects the controller that marks the usages of the symbol at the caret, which the element asks for each frame.
     */
    public synchronized void attachUsageHighlights(UsageHighlightController controller) {
        usageHighlights = controller;
    }

    synchronized UsageHighlightController usageHighlights() {
        return usageHighlights;
    }

    /**
     * Connects the controller that underlines the symbol under a Ctrl+hover, which the element asks for each motion.
     */
    public synchronized void attachLinkHover(LinkHoverController controller) {
        linkHover = controller;
    }

    synchronized LinkHoverController linkHover() {
        return linkHover;
    }

    /**
     * Routes a motion event over the editor: with Ctrl held over an identifier the symbol is underlined, otherwise
     * the underline is cleared. The caret and the selection are left alone.
     *
     * @return true when the underline or its summary changed, so the frame has to be drawn again
     */
    public synchronized boolean hoverLink(MouseEvent event) {
        return element.hoverLink(event);
    }

    /**
     * Clears the Ctrl+hover underline, for a press, a drag or a wheel event over the editor.
     *
     * @return true when an underline was shown
     */
    public synchronized boolean clearLinkHover() {
        return linkHover != null && linkHover.clear();
    }

    /**
     * Connects the controller that supplies the enclosing scope headers pinned above the viewport.
     */
    public synchronized void attachFolding(FoldingController controller) {
        this.folding = controller;
    }

    synchronized FoldingController folding() {
        return folding;
    }

    public synchronized void attachStickyScopes(StickyScopeController controller) {
        stickyScopes = controller;
    }

    synchronized StickyScopeController stickyScopes() {
        return stickyScopes;
    }

    /**
     * Connects the controller that marks overridden and implemented declarations in the gutter.
     */
    public synchronized void attachGutterNavigation(GutterNavigationController controller) {
        gutterNavigation = controller;
    }

    synchronized GutterNavigationController gutterNavigation() {
        return gutterNavigation;
    }

    synchronized int stickyLines() {
        return stickyLines;
    }

    synchronized void stickyLines(int lines) {
        stickyLines = Math.max(0, lines);
    }

    synchronized boolean quickDocumentationTakesKey(KeyEvent key) {
        return quickDocumentation != null && quickDocumentation.takes(OverlayInput.key(key));
    }

    synchronized void quickDocumentationKeyHandled() {
        if (quickDocumentation != null) {
            quickDocumentation.close();
        }
    }

    synchronized void completionKeyHandled(KeyEvent key) {
        if (completion != null) {
            completion.afterEditorKey(key);
        }
    }

    public synchronized Optional<Rect> caretCell() {
        return element.caretCell();
    }

    private EditorDocument.Breakpoints breakpointsOf(Path file) {
        return new EditorDocument.Breakpoints() {
            @Override public Map<Integer, DebugCapability.SourceBreakpoint> snapshot() {
                synchronized (BuiltinEditor.this) { return new TreeMap<>(breakpoints.getOrDefault(file, Map.of())); }
            }
            @Override public void restore(Map<Integer, DebugCapability.SourceBreakpoint> snapshot) {
                synchronized (BuiltinEditor.this) { replaceBreakpoints(file, snapshot); }
            }
            @Override public NavigableMap<Integer, Bookmark> bookmarkSnapshot() {
                synchronized (BuiltinEditor.this) {
                    NavigableMap<Integer, Bookmark> source = bookmarks.get(file);
                    return source == null ? new TreeMap<>() : new TreeMap<>(source);
                }
            }
            @Override public void restoreBookmarks(NavigableMap<Integer, Bookmark> snapshot) {
                synchronized (BuiltinEditor.this) { replaceBookmarks(file, snapshot); }
            }
            @Override public void edited(String before, String after) {
                synchronized (BuiltinEditor.this) {
                    LineShift shift = LineShift.between(before, after);
                    shiftBreakpoints(file, shift);
                    shiftBookmarks(file, shift);
                    navigationHistory.shift(file, line -> {
                        int moved = shift.map(line);
                        return moved >= 0 ? moved : shift.prefix();
                    });
                    EditorDocument active = document();
                    if (active != null && file.equals(active.file())) {
                        navigationHistory.edited(caretPlace());
                    }
                }
            }
        };
    }

    private void shiftBreakpoints(Path file, LineShift shift) {
        Map<Integer, DebugCapability.SourceBreakpoint> source = breakpoints.get(file);
        if (source == null || source.isEmpty()) {
            return;
        }
        Map<Integer, DebugCapability.SourceBreakpoint> shifted = new TreeMap<>();
        source.forEach((line, point) -> {
            int moved = shift.map(line);
            if (moved >= 0) {
                shifted.put(moved, moved == line ? point : point.pendingAt(moved + 1, ""));
            }
        });
        replaceBreakpoints(file, shifted);
    }

    private void replaceBreakpoints(Path file, Map<Integer, DebugCapability.SourceBreakpoint> replacement) {
        Map<Integer, DebugCapability.SourceBreakpoint> current = breakpoints.getOrDefault(file, Map.of());
        if (current.isEmpty() && replacement.isEmpty()) {
            return;
        }
        if (!current.keySet().equals(replacement.keySet())) {
            breakpointGeneration++;
        }
        breakpoints.put(file, new TreeMap<>(replacement));
    }

    synchronized void changed() {
        textGeneration++;
        if (completion != null) {
            completion.refresh();
        }
        EditorDocument document = document();
        if (document != null) {
            Map<Integer, DebugCapability.SourceBreakpoint> source = breakpoints.get(document.file());
            if (source != null) {
                Set<Integer> previousLines = Set.copyOf(source.keySet());
                source.keySet().removeIf(line -> line >= document.lineCount());
                if (!previousLines.equals(source.keySet())) {
                    breakpointGeneration++;
                }
                syncBreakpoints(document.file());
            }
            persistBreakpoints();
        }
        persist();
    }

    public synchronized void restoreSession() { ensureSession(); }
    private void ensureSession() {
        if (sessionLoaded) { return; }
        sessionLoaded = true;
        if (sessionStore == null) { return; }
        try {
            if (breakpointStore != null) {
                for (BreakpointStore.Source source : breakpointStore.load(project)) {
                    Map<Integer, DebugCapability.SourceBreakpoint> restored = breakpoints.computeIfAbsent(source.file(),
                            ignored -> new TreeMap<>());
                    for (int line : source.lines()) {
                        restored.put(line, new DebugCapability.SourceBreakpoint(source.file().toString(), line + 1,
                                DebugCapability.BreakpointState.PENDING, "", null, source.file().toString(),
                                source.conditions().getOrDefault(line, ""), source.logMessages().getOrDefault(line, ""),
                                source.hitConditions().getOrDefault(line, ""), !source.disabledLines().contains(line)));
                    }
                }
                if (!breakpoints.isEmpty()) {
                    breakpointGeneration++;
                }
                for (Path source : List.copyOf(breakpoints.keySet())) {
                    syncBreakpoints(source);
                }
            }
            if (bookmarkStore != null) {
                for (Bookmark bookmark : bookmarkStore.load(project)) {
                    putBookmark(bookmark);
                }
            }
            syncExceptionBreakpoints(null);
            EditorSessionStore.Session session = sessionStore.load(project);
            for (EditorSessionStore.Tab tab : session.tabs()) {
                if (openFile(new OpenRequest(tab.file(), tab.row()), false).isFailure()) {
                    if (tab.recovery() == null) { continue; }
                    try {
                        Path root = project.toRealPath();
                        Path candidate = tab.file().isAbsolute() ? tab.file() : root.resolve(tab.file());
                        Path recoveryFile = candidate.normalize();
                        if (!recoveryFile.startsWith(root)) { continue; }
                        try {
                            if (Files.exists(recoveryFile) && !recoveryFile.toRealPath().startsWith(root)) { continue; }
                        } catch (IOException io) { continue; }
                        EditorDocument recovered = new EditorDocument(recoveryFile, tab.recovery(), null);
                        recovered.breakpoints(breakpointsOf(recoveryFile));
                        documents.add(recovered);
                        active = documents.size() - 1;
                        status = "Recovered unsaved text for unavailable file " + project.relativize(recoveryFile);
                    } catch (IOException | RuntimeException ignored) { continue; }
                }
                if (tab.recovery() != null) { document().recoverText(tab.recovery()); }
                document().position(tab.row(), tab.column());
            }
            if (!documents.isEmpty()) { active = Math.clamp(session.selected(), 0, documents.size() - 1); }
            for (Path source : List.copyOf(breakpoints.keySet())) {
                syncBreakpoints(source);
            }
        } catch (IOException | RuntimeException failure) { status = "Cannot restore editor session: " + failure.getMessage(); }
    }

    @PreDestroy
    public synchronized void persist() {
        if (sessionStore == null || !sessionLoaded) { return; }
        try { sessionStore.save(project, documents, active); }
        catch (IOException failure) { status = "Cannot persist editor session: " + failure.getMessage(); }
    }

    private <T> CapabilityResult<T> failed(String reason, String detail) {
        status = reason + (detail == null || detail.isEmpty() ? "" : ": " + detail);
        return CapabilityResult.failed(new CapabilityFailure(reason, detail));
    }

    private static String projectKey(Path path) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(path.toString().getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static boolean hasMixedLineEndings(String text) {
        boolean crlf = text.contains("\r\n");
        boolean bareLf = text.replace("\r\n", "").contains("\n");
        boolean bareCr = text.replace("\r\n", "").contains("\r");
        return bareCr || (crlf && bareLf);
    }
}
