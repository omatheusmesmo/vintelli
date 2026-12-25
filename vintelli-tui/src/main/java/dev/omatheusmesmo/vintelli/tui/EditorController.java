package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.ShellHighlightTarget;
import dev.omatheusmesmo.vintelli.api.ShellUnifiedDiff;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;
import dev.omatheusmesmo.vintelli.tui.editor.BreakpointsModel;
import dev.omatheusmesmo.vintelli.tui.editor.Bookmark;
import dev.omatheusmesmo.vintelli.tui.editor.BookmarksModel;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.editor.CompletionSite;
import dev.omatheusmesmo.vintelli.tui.editor.QuickDefinition;
import dev.omatheusmesmo.vintelli.tui.editor.RecentLocationsModel;
import dev.omatheusmesmo.vintelli.tui.editor.SelectionCursor;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.symbol.FileStructure;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.omatheusmesmo.vintelli.tui.navigation.NavigationTarget;
import dev.omatheusmesmo.vintelli.tui.navigation.NavigationTargets;
import dev.omatheusmesmo.vintelli.tui.navigation.UsageSearch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import dev.omatheusmesmo.vintelli.tui.editor.GutterNavigationController;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Owns the editor island: the open tabs and the commands on the active
 * document, the breadcrumb navigation with its document symbols, opening and
 * revealing files, the navigation to a symbol with the popup that lists several
 * targets, the editor actions of the global keymap, and opening the highlight
 * and the diff pushed from outside the shell. The shell hands the effects that leave the island
 * (status, focus, project tree, version control refresh) through {@link Host}.
 * It holds no TamboUI type: {@link EditorPanel} draws the state and forwards
 * the events.
 */
final class EditorController {

    /** What the editor reads from the shell and what its commands change there. */
    interface Host {

        void status(String message);

        /** Runs the update on the render thread, for work that finishes on a background thread. */
        void deliverToRenderThread(Runnable update);

        NavigationCapability navigationProvider();

        void refreshVcs();

        void refreshDiagnostics();

        void refreshProjectTree();

        void requestProjectFocus();

        void releaseCapture();

        void takeFocus(String elementId);

        /** The text of a file that is not open in the editor, empty when it cannot be read. */
        Optional<String> readText(Path file);

        /**
         * Opens the popup of navigation targets: closes the other overlays, runs the opener and shows the popup
         * as the top overlay.
         */
        void openNavigationTargets(Runnable opener);

        /** Shows the File Structure popup as the top overlay, after the opener points it at a file. */
        void openFileStructure(Runnable opener);

        /** Shows the Quick Definition popup as the top overlay, after the opener sets its declarations. */
        void openQuickDefinition(Runnable opener);

        /** Shows the Recent Locations popup as the top overlay, after the opener sets its places. */
        void openRecentLocations(Runnable opener);

        /** Shows the View Breakpoints popup as the top overlay, after the opener sets its rows. */
        void openBreakpoints(Runnable opener);
        /** Shows the Bookmarks popup as the top overlay, after the opener sets its bookmarks. */
        void openBookmarks(Runnable opener);

        /**
         * Shows the usages in the Find tool window.
         *
         * @return false when the shell has no Find tool window, and the caller lists the usages in the popup
         */
        boolean showUsages(UsageSearch search);

        /**
         * Shows the supertypes and subtypes of the type in the Type Hierarchy tool window.
         *
         * @return false when the shell has no Type Hierarchy tool window
         */
        default boolean showTypeHierarchy(String symbol, TypeHierarchyCapability.SourcePosition position) {
            return false;
        }

        /**
         * Shows the incoming calls of the symbol in the Call Hierarchy tool window.
         *
         * @return false when the shell has no Call Hierarchy tool window
         */
        default boolean showCallHierarchy(String symbol, CallHierarchyCapability.SourcePosition position) {
            return false;
        }

        /** Adds the attachment to the next prompt of the ACP conversation and shows the ACP Agents window. */
        default void addToAgentContext(AcpChatPort.ContextAttachment attachment) {
            status("ACP Agents is not available");
        }
    }

    private final Path projectRoot;
    private final BuiltinEditor editor;
    private final ProjectTreeController projects;
    private final Host host;
    private final FileIcons icons;
    private final NavigationTargets navigationTargets = new NavigationTargets();
    private final Map<NavigationTarget, NavigationCapability.Location> externalTargets = new HashMap<>();
    private final QuickDefinition quickDefinition = new QuickDefinition();
    private final FileStructure fileStructure = new FileStructure();
    private final QuickDefinitionLoader definitionLoader;
    private final RecentLocationsModel recentLocations = new RecentLocationsModel();
    private final BreakpointsModel breakpoints = new BreakpointsModel();
    private final BookmarksModel bookmarks = new BookmarksModel();
    private final NavigationTargetBuilder targetBuilder;
    private boolean navigationBarFocused;
    private int selectedNavigationSegment;
    private List<StatusBar.Breadcrumb> navigationPaths = List.of();
    private Path navigationSymbolsFile;
    private List<NavigationCapability.DocumentSymbol> navigationSymbols = List.of();
    private final DocumentSymbolsCache symbolsCache = new DocumentSymbolsCache();
    private long navigationRequest;
    private final AtomicReference<PendingNavigation> pendingNavigation = new AtomicReference<>();
    private int lastDiagnosticIndex = -1;

    EditorController(Path projectRoot, BuiltinEditor editor, ProjectTreeController projects, Host host,
            FileIcons icons) {
        this.projectRoot = projectRoot;
        this.editor = editor;
        this.projects = projects;
        this.host = host;
        this.icons = icons;
        this.targetBuilder = new NavigationTargetBuilder(projectRoot, this::sourceText);
        this.definitionLoader = new QuickDefinitionLoader(projectRoot, this::sourceText);
    }

    /** The popup that lists several targets; the shell draws it and routes its keys and clicks here. */
    NavigationTargets navigationTargets() {
        return navigationTargets;
    }

    /** The popup that peeks at a declaration; the shell draws it and routes its keys and wheel here. */
    QuickDefinition quickDefinition() {
        return quickDefinition;
    }

    /**
     * Routes a key to the open Quick Definition popup. Enter opens the declaration shown; a source the editor cannot
     * open, outside the project or not a file, stays in the popup and the status line says why.
     */
    void pressQuickDefinition(OverlayKey key, boolean alt) {
        quickDefinition.press(key, alt).ifPresent(target -> {
            if (!target.externalUri().isEmpty() || !definitionLoader.insideProject(target.file())) {
                host.status(target.header() + " is outside the project, so the editor cannot open it");
                return;
            }
            quickDefinition.close();
            openRevealed(target.file(), target.line());
        });
    }

    /**
     * Shows the source of the declaration of the symbol at the caret in a popup, leaving the document and the caret
     * as they are. The server and the files are read on a virtual thread; the popup opens on the render thread, only
     * while the request is still the pending one and the caret has not moved.
     */
    void openQuickDefinition() {
        if (editor == null || editor.completionSite().isEmpty()) {
            host.status("Open a project file first");
            return;
        }
        NavigationCapability provider = host.navigationProvider();
        if (provider == null) {
            host.status("Navigation provider unavailable");
            return;
        }
        CompletionSite requested = editor.completionSite().orElseThrow();
        NavigationCapability.SourcePosition position = new NavigationCapability.SourcePosition(
                requested.file(), requested.row(), requested.column());
        long request = ++navigationRequest;
        pendingNavigation.set(new PendingNavigation(request, "Quick Definition"));
        host.status("Waiting for the language server: Quick Definition…");
        Thread.ofVirtual().name("vintelli-quick-definition").start(() -> {
            QuickDefinitionLoader.Outcome outcome = definitionLoader.load(provider, position);
            host.deliverToRenderThread(() -> finishQuickDefinition(request, requested, outcome));
        });
    }

    private void finishQuickDefinition(long request, CompletionSite requested, QuickDefinitionLoader.Outcome outcome) {
        PendingNavigation current = pendingNavigation.get();
        if (current == null || current.request() != request || !pendingNavigation.compareAndSet(current, null)) {
            return;
        }
        if (!editor.completionSite().equals(Optional.of(requested))) {
            host.status("Quick Definition dropped: the caret moved");
        } else if (outcome.targets().isEmpty()) {
            host.status(outcome.problem());
        } else {
            host.openQuickDefinition(() -> quickDefinition.open(outcome.targets()));
            host.status("Quick Definition: " + outcome.targets().getFirst().header());
        }
    }

    /** The popup that lists the members of the active file; the shell draws it and routes its input here. */
    FileStructure fileStructure() {
        return fileStructure;
    }

    /**
     * Shows the outline of the active file in a popup. The popup opens at once and the document symbols, the same
     * the Structure tool window reads, are asked on a virtual thread.
     */
    void openFileStructure() {
        if (editor == null || editor.activeDocument().isEmpty()) {
            host.status("Open a file to see its structure");
            return;
        }
        NavigationCapability provider = host.navigationProvider();
        if (provider == null) {
            host.status("Navigation provider unavailable");
            return;
        }
        BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
        Path file = Path.of(document.file());
        AtomicLong request = new AtomicLong();
        host.openFileStructure(() -> request.set(fileStructure.open(file, document.line())));
        host.status("File Structure: type to filter, Enter jumps, Escape closes");
        Thread.ofVirtual().name("vintelli-file-structure").start(() -> {
            CapabilityResult<List<NavigationCapability.DocumentSymbol>> symbols = outlineOf(provider, file);
            host.deliverToRenderThread(() -> fileStructure.publish(request.get(), symbols));
        });
    }

    private static CapabilityResult<List<NavigationCapability.DocumentSymbol>> outlineOf(NavigationCapability provider,
            Path file) {
        try {
            return provider.documentSymbols(file);
        } catch (RuntimeException failure) {
            return CapabilityResult.failed(new CapabilityFailure("LSP unavailable", failure.getMessage()));
        }
    }

    /** Routes a key to the open File Structure popup; Enter moves the caret to the selected symbol. */
    void pressFileStructure(OverlayKey key, int codePoint) {
        fileStructure.press(key, codePoint).ifPresent(this::openStructureTarget);
    }

    /** Routes a click to the open File Structure popup. */
    void clickFileStructure(int x, int y) {
        fileStructure.click(x, y).ifPresent(this::openStructureTarget);
    }

    private void openStructureTarget(FileStructure.Target target) {
        openFile(target.file(), target.line());
    }

    RecentLocationsModel recentLocations() {
        return recentLocations;
    }

    BreakpointsModel breakpoints() {
        return breakpoints;
    }

    /** Routes a click on the View Breakpoints popup: a click on a row opens that breakpoint. */
    void pointBreakpoints(int x, int y, boolean click, int scroll) {
        breakpoints.pointer(x, y, click, scroll).ifPresent(row -> openRevealed(row.file(), row.line()));
    }

    BookmarksModel bookmarks() {
        return bookmarks;
    }

    /**
     * Routes a key to the open navigation popup: Enter opens the selected target in the editor.
     */
    void pressNavigationTargets(OverlayKey key, int codePoint) {
        navigationTargets.press(key, codePoint).ifPresent(this::openTarget);
    }

    /** Routes a pointer event to the open navigation popup: a click on a row opens that target in the editor. */
    void pointNavigationTargets(int x, int y, boolean click, int scroll) {
        navigationTargets.pointer(x, y, click, scroll).ifPresent(this::openTarget);
    }

    void openTarget(NavigationTarget target) {
        NavigationCapability.Location external = externalTargets.get(target);
        if (external == null) {
            openRevealed(target.file(), target.line());
        } else {
            peekExternal(external);
        }
    }

    /**
     * Follows a gutter navigation marker: a single super declaration opens at once; implementations, or several
     * targets, are listed in the navigation popup.
     */
    void openGutterTargets(GutterNavigationController.Marker marker) {
        List<NavigationCapability.Location> locations = new ArrayList<>(marker.supers());
        locations.addAll(marker.implementations());
        List<NavigationTarget> targets = targetBuilder.build(locations, marker.symbol());
        if (marker.implementations().isEmpty() && locations.size() == 1) {
            externalTargets.clear();
            rememberExternal(targets, locations);
            openTarget(targets.getFirst());
            return;
        }
        String title = marker.implementations().isEmpty() ? "Choose Super Declaration"
                : marker.supers().isEmpty() ? "Choose Implementation" : "Super Declarations and Implementations";
        listTargets(title, targets);
        rememberExternal(targets, locations);
    }

    private void rememberExternal(List<NavigationTarget> targets, List<NavigationCapability.Location> locations) {
        for (int index = 0; index < targets.size(); index++) {
            if (!locations.get(index).externalUri().isEmpty()) {
                externalTargets.put(targets.get(index), locations.get(index));
            }
        }
    }

    private void peekExternal(NavigationCapability.Location location) {
        NavigationCapability provider = host.navigationProvider();
        Optional<CompletionSite> site = editor.completionSite();
        if (provider == null || site.isEmpty()) {
            host.status("Navigation provider unavailable");
            return;
        }
        long request = ++navigationRequest;
        pendingNavigation.set(new PendingNavigation(request, "Go to Super Declaration"));
        host.status("Waiting for the language server: Go to Super Declaration…");
        Thread.ofVirtual().name("vintelli-super-declaration").start(() -> {
            QuickDefinitionLoader.Outcome outcome = definitionLoader.sourcesOf(provider, List.of(location));
            host.deliverToRenderThread(() -> finishQuickDefinition(request, site.get(), outcome));
        });
    }

    private Optional<String> sourceText(Path file) {
        return editor == null ? host.readText(file) : editor.openText(file).or(() -> host.readText(file));
    }

    List<StatusBar.Breadcrumb> navigationSegments() {
        return navigationPaths;
    }

    boolean navigationBarFocused() {
        return navigationBarFocused;
    }

    StatusBar.Navigation statusNavigation() {
        return new StatusBar.Navigation(navigationPaths, selectedNavigationSegment, navigationBarFocused);
    }

    /**
     * Opens the file of a highlight pushed from outside the shell with the caret on its line. An open document
     * keeps its unsaved text, and the editor rejects a path that resolves outside the project.
     */
    void showHighlight(ShellHighlightTarget target) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        Path file = editor.project().resolve(target.file()).normalize();
        if (!Files.isRegularFile(file)) {
            host.status("Cannot highlight " + target.file() + ": no such file");
            return;
        }
        openRevealed(file, target.line() - 1);
    }

    /** Shows a diff pushed from outside the shell in a diff tab. */
    void showPushedDiff(ShellUnifiedDiff pushed) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        editor.openPatchDiff(pushed.title(), pushed.unifiedDiff());
        host.status(editor.status());
    }

    /**
     * Routes a click on the editor bar: a middle click or a click on the close
     * icon closes that tab, and a click on a tab title selects it and focuses
     * the text.
     *
     * @return true when the click landed on a tab or its close icon
     */
    boolean clickEditorBar(int x, int y, boolean middleClick) {
        if (editor == null) {
            return false;
        }
        if (middleClick) {
            int tab = editor.anyTabAt(x, y);
            if (tab >= 0) {
                closeTab(tab);
                return true;
            }
            return false;
        }
        int closeTab = editor.closeTabAt(x, y);
        if (closeTab >= 0) {
            closeTab(closeTab);
            return true;
        }
        int tab = editor.tabAt(x, y);
        if (tab >= 0) {
            editor.selectTab(tab);
            editor.requestFocus();
            host.status("Editor tab: " + editor.activeTabLabel());
            return true;
        }
        return false;
    }

    boolean hoverEditorBar(int x, int y) {
        return editor != null && editor.hoverTabBar(x, y);
    }

    /**
     * Rebuilds the breadcrumb segments of the active document. The editor content
     * and the status bar call it while they render, under the frame lock, so the
     * segments change in the same pass that draws them.
     */
    void refreshNavigation() {
        if (editor == null || editor.activeDocument().isEmpty()) {
            navigationPaths = List.of();
            navigationSymbolsFile = null;
            return;
        }
        Path file = Path.of(editor.activeDocument().orElseThrow().file()).toAbsolutePath().normalize();
        BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
        Path root = projectRoot.toAbsolutePath().normalize();
        try {
            Path relative = root.relativize(file);
            List<StatusBar.Breadcrumb> paths = new ArrayList<>(
                    StatusBar.pathBreadcrumbs(root, relative, icons.iconFor(file.toString())));
            if (!file.equals(navigationSymbolsFile)) {
                navigationSymbolsFile = file;
                symbolsCache.request(file, host.navigationProvider(), host::deliverToRenderThread);
            }
            navigationSymbols = symbolsCache.published(file);
            List<NavigationCapability.DocumentSymbol> containing = new ArrayList<>();
            collectContainingSymbols(navigationSymbols, document.line(), containing);
            paths.addAll(StatusBar.symbolBreadcrumbs(file, containing));
            navigationPaths = List.copyOf(paths);
            selectedNavigationSegment = Math.clamp(selectedNavigationSegment, 0, paths.size() - 1);
            if (!navigationBarFocused) {
                selectedNavigationSegment = paths.size() - 1;
            }
        } catch (IllegalArgumentException outsideProject) {
            navigationPaths = List.of();
        }
    }

    void focusNavigationBar() {
        refreshNavigation();
        if (navigationPaths.isEmpty()) {
            host.status("Open a project file to navigate its path");
            return;
        }
        navigationBarFocused = true;
        host.takeFocus(StatusBarElement.ID);
        host.status("Navigation bar: arrows move, Enter opens, Escape returns to editor");
    }

    void leaveNavigationBar() {
        navigationBarFocused = false;
    }

    void returnToEditor() {
        navigationBarFocused = false;
        editor.requestFocus();
    }

    void previousNavigationSegment() {
        selectedNavigationSegment = Math.max(0, selectedNavigationSegment - 1);
    }

    void nextNavigationSegment() {
        selectedNavigationSegment = Math.min(navigationPaths.size() - 1, selectedNavigationSegment + 1);
    }

    /**
     * Opens the breadcrumb segment that the bar cursor is on.
     *
     * @return false when there is no segment to open
     */
    boolean openSelectedSegment() {
        if (navigationPaths.isEmpty()) {
            return false;
        }
        navigateToBreadcrumb(selectedNavigationSegment);
        return true;
    }

    void navigateToBreadcrumb(int segment) {
        if (segment < 0 || segment >= navigationPaths.size()) {
            return;
        }
        StatusBar.Breadcrumb breadcrumb = navigationPaths.get(segment);
        Path path = breadcrumb.path();
        navigationBarFocused = false;
        if (breadcrumb.line() >= 0) {
            editor.open(new OpenRequest(path, breadcrumb.line()));
            editor.requestFocus();
        } else if (Files.isDirectory(path)) {
            Path relative = projectRoot.relativize(path);
            projects.expandPrefixes(relative);
            host.refreshProjectTree();
            projects.selectPath(relative.toString().replace('\\', '/'));
            host.requestProjectFocus();
        } else {
            revealFile(path);
            host.requestProjectFocus();
        }
    }

    private static void collectContainingSymbols(List<NavigationCapability.DocumentSymbol> symbols, int line,
            List<NavigationCapability.DocumentSymbol> result) {
        for (NavigationCapability.DocumentSymbol symbol : symbols) {
            if (line >= symbol.startLine() && line <= symbol.endLine()) {
                result.add(symbol);
                collectContainingSymbols(symbol.children(), line, result);
                return;
            }
        }
    }

    void openFile(Path file, int line) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        if (editor.open(new OpenRequest(file, line)).isFailure()) {
            host.status(editor.status());
            return;
        }
        host.refreshVcs();
        host.refreshDiagnostics();
        host.status(editor.status());
    }

    void openRevealed(Path file, int line) {
        revealFile(file);
        openFile(file, line);
    }

    void openSelectedFile() {
        projects.activateSelected().ifPresent(file -> openFile(file, 0));
    }

    void openActiveFileLine(int line) {
        if (editor == null) {
            return;
        }
        editor.activeDocument().ifPresent(document -> {
            host.releaseCapture();
            openFile(Path.of(document.file()), line);
        });
    }

    void openDiagnostic(Diagnostic problem) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        try {
            Path root = editor.project().toRealPath();
            Path file = problem.filePath().isAbsolute() ? problem.filePath() : root.resolve(problem.filePath());
            file = file.toRealPath();
            if (!file.startsWith(root)) {
                host.status("Diagnostic file is outside the project");
                return;
            }
            revealFile(file);
            host.releaseCapture();
            openFile(file, problem.startLine());
        } catch (IOException unavailable) {
            host.status("Diagnostic file is unavailable");
        }
    }

    void revealFile(Path file) {
        if (file == null) {
            return;
        }
        String relative = projects.expandToFile(file);
        if (relative != null) {
            host.refreshProjectTree();
            projects.selectPath(relative);
        }
    }

    void revealActiveFile() {
        if (editor == null || editor.activeDocument() == null) {
            host.status("No active file");
            return;
        }
        revealFile(Path.of(editor.activeDocument().orElseThrow().file()));
    }

    /**
     * Go to Definition ({@code references} false) and Find Usages ({@code references} true) for the symbol at the
     * caret. The language server is asked on a virtual thread, so the key press returns to the event loop at once;
     * the answer is applied on the render thread and only while its request is still the pending one. The pending
     * request lives in an atomic reference, so a cancel and a late answer cannot both win. One location is opened
     * at once. Several are listed: the usages in the Find tool window, the targets of a definition in the popup at
     * the caret. A definition that is the symbol under the caret itself lists the usages of the declaration
     * instead.
     */
    void navigateToSymbol(boolean references) {
        if (editor == null || editor.activeDocument().isEmpty()) {
            host.status("Open a project file first");
            return;
        }
        NavigationCapability provider = host.navigationProvider();
        if (provider == null) {
            host.status("Navigation provider unavailable");
            return;
        }
        BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
        NavigationCapability.SourcePosition position = new NavigationCapability.SourcePosition(
                Path.of(document.file()), document.line(), document.column());
        Identifier symbol = Identifier.at(document.text(), document.line(), document.column());
        String label = references ? "Find Usages" : "Go to Definition";
        long request = ++navigationRequest;
        pendingNavigation.set(new PendingNavigation(request, label));
        host.status("Waiting for the language server: " + label + "…");
        Thread.ofVirtual().name("vintelli-navigation").start(() -> {
            CapabilityResult<List<NavigationCapability.Location>> result = references
                    ? ask(() -> provider.references(position, true)) : ask(() -> provider.definition(position));
            host.deliverToRenderThread(
                    () -> finishNavigation(request, references, provider, position, symbol, result));
        });
    }

    /** True while a navigation request waits for the language server. */
    boolean navigationPending() {
        return pendingNavigation.get() != null;
    }

    /**
     * Drops the pending navigation request; its answer is ignored when it arrives.
     *
     * @return false when no request was pending
     */
    boolean cancelPendingNavigation() {
        PendingNavigation cancelled = pendingNavigation.getAndSet(null);
        if (cancelled == null) {
            return false;
        }
        host.status(cancelled.label() + " cancelled");
        return true;
    }

    private void finishNavigation(long request, boolean references, NavigationCapability provider,
            NavigationCapability.SourcePosition position, Identifier symbol,
            CapabilityResult<List<NavigationCapability.Location>> result) {
        PendingNavigation current = pendingNavigation.get();
        if (current == null || current.request() != request) {
            return;
        }
        if (!(result instanceof CapabilityResult.Ok<List<NavigationCapability.Location>> ok) || ok.value().isEmpty()) {
            if (pendingNavigation.compareAndSet(current, null)) {
                host.status(result.failureOf().map(failure -> failure.reason() + ": " + failure.detail())
                        .orElse(references ? "No usages found" : "No definition found"));
            }
            return;
        }
        if (references) {
            if (pendingNavigation.compareAndSet(current, null)) {
                listUsages(symbol.text(), ok.value(), true);
            }
        } else if (onSymbol(ok.value(), position, symbol)) {
            host.status("Waiting for the language server: Find Usages…");
            startUsages(request, provider, position, symbol.text());
        } else if (pendingNavigation.compareAndSet(current, null)) {
            if (ok.value().size() == 1) {
                openTarget(targetBuilder.build(ok.value(), symbol.text()).getFirst());
            } else {
                listTargets("Choose Declaration", targetBuilder.build(ok.value(), symbol.text()));
            }
        }
    }

    private void startUsages(long request, NavigationCapability provider,
            NavigationCapability.SourcePosition position, String symbol) {
        Thread.ofVirtual().name("vintelli-navigation-usages").start(() -> {
            CapabilityResult<List<NavigationCapability.Location>> usages =
                    ask(() -> provider.references(position, false));
            host.deliverToRenderThread(() -> finishUsages(request, symbol, usages));
        });
    }

    private void finishUsages(long request, String symbol,
            CapabilityResult<List<NavigationCapability.Location>> usages) {
        PendingNavigation current = pendingNavigation.get();
        if (current == null || current.request() != request || !pendingNavigation.compareAndSet(current, null)) {
            return;
        }
        if (usages instanceof CapabilityResult.Ok<List<NavigationCapability.Location>> ok && !ok.value().isEmpty()) {
            listUsages(symbol, ok.value(), false);
        } else {
            host.status(usages.failureOf().map(failure -> failure.reason() + ": " + failure.detail())
                    .orElse("No usages found"));
        }
    }

    private static CapabilityResult<List<NavigationCapability.Location>> ask(
            Supplier<CapabilityResult<List<NavigationCapability.Location>>> call) {
        try {
            return call.get();
        } catch (RuntimeException failure) {
            return CapabilityResult.failed(new CapabilityFailure("Navigation failed", failure.getMessage()));
        }
    }

    /** The navigation request that waits for the language server, and the name the status line shows for it. */
    private record PendingNavigation(long request, String label) { }

    private void openTypeHierarchy() {
        if (editor == null || editor.activeDocument().isEmpty()) {
            host.status("No file open");
            return;
        }
        BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
        Identifier symbol = Identifier.at(document.text(), document.line(), document.column());
        if (symbol.text().isEmpty()) {
            host.status("No type at the caret");
            return;
        }
        TypeHierarchyCapability.SourcePosition position = new TypeHierarchyCapability.SourcePosition(
                Path.of(document.file()), document.line(), document.column());
        if (!host.showTypeHierarchy(symbol.text(), position)) {
            host.status("The Type Hierarchy tool window is not available");
        }
    }

    private void openCallHierarchy() {
        if (editor == null || editor.activeDocument().isEmpty()) {
            host.status("No file open");
            return;
        }
        BuiltinEditor.DocumentView document = editor.activeDocument().orElseThrow();
        Identifier symbol = Identifier.at(document.text(), document.line(), document.column());
        if (symbol.text().isEmpty()) {
            host.status("No symbol at the caret");
            return;
        }
        CallHierarchyCapability.SourcePosition position = new CallHierarchyCapability.SourcePosition(
                Path.of(document.file()), document.line(), document.column());
        if (!host.showCallHierarchy(symbol.text(), position)) {
            host.status("The Call Hierarchy tool window is not available");
        }
    }

    private void listUsages(String symbol, List<NavigationCapability.Location> locations, boolean window) {
        List<NavigationTarget> targets = targetBuilder.build(locations, symbol);
        UsageSearch search = new UsageSearch(symbol, targets);
        if (window && host.showUsages(search)) {
            host.status(search.header());
        } else if (targets.size() == 1) {
            openTarget(targets.getFirst());
        } else {
            listTargets(usagesTitle(symbol), targets);
        }
    }

    private void listTargets(String title, List<NavigationTarget> targets) {
        externalTargets.clear();
        host.openNavigationTargets(() -> navigationTargets.open(title, targets));
        host.status(title + ": " + targets.size() + " targets");
    }

    private static String usagesTitle(String symbol) {
        return symbol.isEmpty() ? "Usages" : "Usages of " + symbol;
    }

    private static boolean onSymbol(List<NavigationCapability.Location> found,
            NavigationCapability.SourcePosition position, Identifier symbol) {
        Path file = position.filePath().toAbsolutePath().normalize();
        return found.stream().anyMatch(location -> location.filePath().toAbsolutePath().normalize().equals(file)
                && location.line() == position.line() && location.column() >= symbol.start()
                && location.column() <= symbol.end());
    }

    /**
     * The identifier under the caret: the characters of a Java identifier that contain the column or end right
     * before it, as IntelliJ resolves a caret placed after the last letter. An empty identifier is the caret column.
     */
    private record Identifier(String text, int start, int end) {

        static Identifier at(String document, int line, int column) {
            String text = document.lines().skip(line).findFirst().orElse("");
            int caret = Math.clamp(column, 0, text.length());
            int start = caret;
            while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) {
                start--;
            }
            int end = caret;
            while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) {
                end++;
            }
            return new Identifier(text.substring(start, end), start, end);
        }
    }

    void closeActiveTab() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        finishClose(editor.closeActive());
    }

    private void closeTab(int index) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        finishClose(editor.closeTab(index));
    }

    private void finishClose(BuiltinEditor.CloseResult result) {
        if (result == BuiltinEditor.CloseResult.CLOSED) {
            forgetClosedSymbols();
            host.refreshDiagnostics();
        }
        host.status(result == BuiltinEditor.CloseResult.CONFIRM_REQUIRED ? editor.status()
                : result == BuiltinEditor.CloseResult.EMPTY ? "No editor tab is open" : "Tab closed");
    }

    private void forgetClosedSymbols() {
        navigationSymbolsFile = null;
        Set<Path> openFiles = new HashSet<>();
        for (BuiltinEditor.TabView tab : editor.tabs()) {
            openFiles.add(editor.project().resolve(tab.file()).toAbsolutePath().normalize());
        }
        symbolsCache.retain(openFiles);
    }

    void navigateHistory(boolean back) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        boolean moved = back ? editor.navigateBack() : editor.navigateForward();
        if (moved) {
            editor.activeDocument().ifPresent(document -> revealFile(Path.of(document.file())));
            host.refreshVcs();
            host.refreshDiagnostics();
        }
        host.status(editor.status());
    }

    void navigateLastEdit() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        boolean moved = editor.navigateLastEdit();
        if (moved) {
            editor.activeDocument().ifPresent(document -> revealFile(Path.of(document.file())));
            host.refreshVcs();
            host.refreshDiagnostics();
        }
        host.status(editor.status());
    }

    void openRecentLocations() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        List<RecentLocationsModel.Row> rows = recentRows();
        if (rows.isEmpty()) {
            host.status("No recent location yet");
            return;
        }
        host.openRecentLocations(() -> recentLocations.open(rows));
        host.status("Recent Locations: type to filter, Tab shows changed only, Enter opens");
    }

    void openBreakpoints() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        List<BreakpointsModel.Row> rows = breakpointRows();
        if (rows.isEmpty()) {
            host.status("No breakpoints in this project");
            return;
        }
        host.openBreakpoints(() -> breakpoints.open(rows));
        host.status("Breakpoints: Enter opens, Space enables or disables, Delete removes");
    }

    /**
     * Applies what the View Breakpoints popup chose: Enter opens the breakpoint, while Space and Delete change it
     * through the editor and refresh the rows the popup shows.
     */
    void breakpointCommand(BreakpointsModel.Command command) {
        BreakpointsModel.Row row = command.row();
        switch (command.action()) {
            case OPEN -> openRevealed(row.file(), row.line());
            case REMOVE -> editor.removeBreakpoint(row.file(), row.line());
            case TOGGLE -> editor.setBreakpointEnabled(row.file(), row.line(), !row.breakpoint().enabled());
        }
        if (command.action() == BreakpointsModel.Action.OPEN) {
            return;
        }
        List<BreakpointsModel.Row> rows = breakpointRows();
        if (rows.isEmpty()) {
            breakpoints.close();
        } else {
            breakpoints.refresh(rows);
        }
        host.status(editor.status());
    }

    private void removeAllBreakpoints() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        int removed = editor.removeAllBreakpoints();
        host.status(removed == 0 ? "No breakpoints in this project" : editor.status());
    }

    private List<BreakpointsModel.Row> breakpointRows() {
        Map<Path, Optional<String>> texts = new HashMap<>();
        List<BreakpointsModel.Row> rows = new ArrayList<>();
        for (BuiltinEditor.ProjectBreakpoint location : editor.breakpointLocations()) {
            Path file = location.file();
            Optional<String> text = texts.computeIfAbsent(file, this::sourceText);
            String line = text.map(source -> lineOf(source, location.row())).orElse("");
            rows.add(new BreakpointsModel.Row(file, editor.project().relativize(file).toString(), location.row(), line,
                    location.breakpoint()));
        }
        return rows;
    }

    private static String lineOf(String source, int row) {
        String[] lines = source.split("\n", -1);
        return row >= 0 && row < lines.length ? lines[row] : "";
    }

    private List<RecentLocationsModel.Row> recentRows() {
        Map<Path, List<NavigationCapability.DocumentSymbol>> symbolsByFile = new HashMap<>();
        List<RecentLocationsModel.Row> rows = new ArrayList<>();
        for (BuiltinEditor.RecentLocation location : editor.recentLocations()) {
            Path file = location.file();
            if (!Files.isRegularFile(file)) {
                continue;
            }
            List<NavigationCapability.DocumentSymbol> containing = new ArrayList<>();
            collectContainingSymbols(symbolsByFile.computeIfAbsent(file, this::documentSymbolsOf),
                    location.line(), containing);
            String method = containing.isEmpty() ? "" : containing.getLast().name();
            String header = file.getFileName() + (method.isEmpty() ? "" : " · " + method);
            rows.add(new RecentLocationsModel.Row(file, location.line(), location.changed(), header,
                    snippetAround(file, location.line())));
        }
        return rows;
    }

    private List<NavigationCapability.DocumentSymbol> documentSymbolsOf(Path file) {
        Path key = file.toAbsolutePath().normalize();
        symbolsCache.requestIfAbsent(key, host.navigationProvider(), host::deliverToRenderThread);
        return symbolsCache.published(key);
    }

    private List<String> snippetAround(Path file, int line) {
        return sourceText(file).map(text -> {
            String[] lines = text.split("\n", -1);
            List<String> snippet = new ArrayList<>();
            for (int index = Math.max(0, line - 1); index <= Math.min(lines.length - 1, line + 1); index++) {
                snippet.add(lines[index]);
            }
            return List.copyOf(snippet);
        }).orElse(List.of());
    }

    void openBookmarks() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        List<BookmarksModel.Row> rows = bookmarkRows();
        if (rows.isEmpty()) {
            host.status("No bookmark yet; F11 toggles one on the caret line");
            return;
        }
        host.openBookmarks(() -> bookmarks.open(rows));
        host.status("Bookmarks: type to filter, F2 edits the description, Delete removes, Enter opens");
    }

    /** Applies what the Bookmarks popup confirmed: Enter opens the bookmark, Delete removes it, F2 saves its text. */
    void bookmarkChoice(BookmarksModel.Choice choice) {
        if (editor == null) {
            return;
        }
        BookmarksModel.Row row = choice.row();
        switch (choice.command()) {
            case OPEN -> openRevealed(row.file(), row.line());
            case REMOVE -> {
                editor.removeBookmark(row.file(), row.line());
                bookmarks.replaceRows(bookmarkRows());
                host.status(editor.status());
            }
            case DESCRIBE -> {
                editor.describeBookmark(row.file(), row.line(), choice.text());
                bookmarks.replaceRows(bookmarkRows());
                host.status(editor.status());
            }
        }
    }

    private void toggleBookmark(boolean withMnemonic) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        editor.toggleBookmarkAtCaret(withMnemonic);
        host.status(editor.status());
    }

    private List<BookmarksModel.Row> bookmarkRows() {
        List<BookmarksModel.Row> rows = new ArrayList<>();
        for (Bookmark bookmark : editor.bookmarks()) {
            if (Files.isRegularFile(bookmark.file())) {
                rows.add(new BookmarksModel.Row(bookmark.file(), bookmark.line(), bookmark.mnemonic(),
                        bookmark.description(), location(bookmark.file(), bookmark.line()),
                        sourceLine(bookmark.file(), bookmark.line())));
            }
        }
        return rows;
    }

    private String location(Path file, int line) {
        String shown = file.startsWith(projectRoot) ? projectRoot.relativize(file).toString() : file.toString();
        return shown + ":" + (line + 1);
    }

    private String sourceLine(Path file, int line) {
        return sourceText(file).map(text -> {
            String[] lines = text.split("\n", -1);
            return line < lines.length ? lines[line].strip() : "";
        }).orElse("");
    }

    void selectEditorTab(boolean next) {
        if (editor == null || !editor.hasOpenTab() && editor.tabs().isEmpty()) {
            host.status("No editor tab is open");
            return;
        }
        if (next) {
            editor.nextTab();
        } else {
            editor.previousTab();
        }
        editor.requestFocus();
        host.status("Editor tab: " + editor.activeTabLabel());
    }

    void saveActiveFile() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        editor.save();
        host.refreshVcs();
        host.refreshDiagnostics();
        host.status(editor.status());
    }

    private void runClipboardAction(Runnable action) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        action.run();
        host.status(editor.status());
    }

    void editorUndo() {
        if (editor == null || !editor.undo()) {
            host.status(editor == null ? "Built-in editor unavailable" : "Nothing to undo");
        } else {
            host.status("Undo");
        }
    }

    void editorRedo() {
        if (editor == null || !editor.redo()) {
            host.status(editor == null ? "Built-in editor unavailable" : "Nothing to redo");
        } else {
            host.status("Redo");
        }
    }

    void toggleImportFold() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
        } else {
            editor.toggleImportFold();
            host.status(editor.status());
        }
    }

    private void runFold(Consumer<BuiltinEditor> command) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
        } else {
            command.accept(editor);
            host.status(editor.status());
        }
    }

    private void duplicateLine() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
        } else {
            editor.duplicateLine();
            host.status(editor.status());
        }
    }

    private void selectAll() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
        } else {
            editor.selectAll();
            host.status(editor.status());
        }
    }

    private void extendSelection() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        List<SelectionCursor> enclosing = editor.selectionSpotForExpansion()
                .map(this::enclosingRanges).orElse(List.of());
        editor.extendSelection(enclosing);
        host.status(editor.status());
    }

    private void shrinkSelection() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        editor.shrinkSelection();
        host.status(editor.status());
    }

    /** The ranges the language server gives around the caret; empty when there is no provider or it cannot answer. */
    private List<SelectionCursor> enclosingRanges(BuiltinEditor.SelectionSpot spot) {
        NavigationCapability provider = host.navigationProvider();
        if (provider == null) {
            return List.of();
        }
        try {
            CapabilityResult<List<CodeActionCapability.SourceRange>> result = provider.selectionRanges(
                    new NavigationCapability.SourcePosition(spot.file(), spot.line(), spot.column()));
            if (result instanceof CapabilityResult.Ok<List<CodeActionCapability.SourceRange>> ok) {
                return ok.value().stream().map(EditorController::cursorOf).toList();
            }
            return List.of();
        } catch (RuntimeException unavailable) {
            return List.of();
        }
    }

    private static SelectionCursor cursorOf(CodeActionCapability.SourceRange range) {
        return new SelectionCursor(range.startLine(), range.startColumn(), range.endLine(), range.endColumn());
    }

    private void addToAgentContext() {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        editor.agentContextAttachment().ifPresentOrElse(host::addToAgentContext,
                () -> host.status("Open a project file to add it to the agent context"));
    }

    private void runDiffAction(Runnable action) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        action.run();
        editor.requestFocus();
        host.status(editor.status());
    }

    private void toggleBreakpoint() {
        if (editor == null || !editor.toggleBreakpointAtCaret()) {
            host.status("Open a project file to toggle a breakpoint");
            return;
        }
        host.status("Breakpoint toggled at line " + (editor.activeDocument().orElseThrow().line() + 1));
    }

    private void toggleExceptionBreakpoint(boolean caught) {
        if (editor == null) {
            host.status("Built-in editor unavailable");
            return;
        }
        host.status(editor.toggleExceptionBreakpoint(caught,
                message -> host.deliverToRenderThread(() -> host.status(message))));
    }

    /**
     * Runs an editor action of the global keymap. The overlays close before the
     * action, as every shell command does. Returns false for every other action.
     */
    boolean handle(String actionId, Runnable closeOverlays) {
        return switch (actionId) {
            case KeyActions.FOCUS_NAVIGATION_BAR -> {
                closeOverlays.run();
                focusNavigationBar();
                yield true;
            }
            case KeyActions.OPEN_FILE -> {
                closeOverlays.run();
                openSelectedFile();
                yield true;
            }
            case KeyActions.SAVE -> {
                closeOverlays.run();
                saveActiveFile();
                yield true;
            }
            case KeyActions.UNDO -> {
                closeOverlays.run();
                editorUndo();
                yield true;
            }
            case KeyActions.REDO -> {
                closeOverlays.run();
                editorRedo();
                yield true;
            }
            case KeyActions.CUT -> {
                closeOverlays.run();
                runClipboardAction(editor == null ? null : editor::cutSelection);
                yield true;
            }
            case KeyActions.COPY -> {
                closeOverlays.run();
                runClipboardAction(editor == null ? null : editor::copySelection);
                yield true;
            }
            case KeyActions.PASTE -> {
                closeOverlays.run();
                runClipboardAction(editor == null ? null : editor::pasteClipboard);
                yield true;
            }
            case KeyActions.CLOSE_TAB -> {
                closeOverlays.run();
                closeActiveTab();
                yield true;
            }
            case KeyActions.NEXT_TAB -> {
                closeOverlays.run();
                selectEditorTab(true);
                yield true;
            }
            case KeyActions.PREVIOUS_TAB -> {
                closeOverlays.run();
                selectEditorTab(false);
                yield true;
            }
            case KeyActions.DEFINITION -> {
                closeOverlays.run();
                navigateToSymbol(false);
                yield true;
            }
            case KeyActions.FILE_STRUCTURE -> {
                closeOverlays.run();
                openFileStructure();
                yield true;
            }
            case KeyActions.QUICK_DEFINITION -> {
                closeOverlays.run();
                openQuickDefinition();
                yield true;
            }
            case KeyActions.USAGES -> {
                closeOverlays.run();
                navigateToSymbol(true);
                yield true;
            }
            case KeyActions.CALL_HIERARCHY -> {
                closeOverlays.run();
                openCallHierarchy();
                yield true;
            }
            case KeyActions.DIFF_NEXT_HUNK, KeyActions.DIFF_PREVIOUS_HUNK -> {
                closeOverlays.run();
                runDiffAction(() -> editor.diffHunk(KeyActions.DIFF_NEXT_HUNK.equals(actionId)));
                yield true;
            }
            case KeyActions.DIFF_TOGGLE_UNIFIED -> {
                closeOverlays.run();
                runDiffAction(editor == null ? null : editor::toggleDiffLayout);
                yield true;
            }
            case KeyActions.NAVIGATION_BACK -> {
                closeOverlays.run();
                navigateHistory(true);
                yield true;
            }
            case KeyActions.NAVIGATION_FORWARD -> {
                closeOverlays.run();
                navigateHistory(false);
                yield true;
            }
            case KeyActions.RECENT_LOCATIONS -> {
                closeOverlays.run();
                openRecentLocations();
                yield true;
            }
            case KeyActions.LAST_EDIT_LOCATION -> {
                closeOverlays.run();
                navigateLastEdit();
                yield true;
            }
            case KeyActions.TYPE_HIERARCHY -> {
                closeOverlays.run();
                openTypeHierarchy();
                yield true;
            }
            case KeyActions.TOGGLE_IMPORT_FOLD -> {
                closeOverlays.run();
                toggleImportFold();
                yield true;
            }
            case KeyActions.FOLD -> {
                closeOverlays.run();
                runFold(BuiltinEditor::fold);
                yield true;
            }
            case KeyActions.UNFOLD -> {
                closeOverlays.run();
                runFold(BuiltinEditor::unfold);
                yield true;
            }
            case KeyActions.FOLD_ALL -> {
                closeOverlays.run();
                runFold(BuiltinEditor::foldAll);
                yield true;
            }
            case KeyActions.UNFOLD_ALL -> {
                closeOverlays.run();
                runFold(BuiltinEditor::unfoldAll);
                yield true;
            }
            case KeyActions.TOGGLE_BREAKPOINT -> {
                closeOverlays.run();
                toggleBreakpoint();
                yield true;
            }
            case KeyActions.DEBUG_EXCEPTION_UNCAUGHT -> {
                closeOverlays.run();
                toggleExceptionBreakpoint(false);
                yield true;
            }
            case KeyActions.DEBUG_EXCEPTION_CAUGHT -> {
                closeOverlays.run();
                toggleExceptionBreakpoint(true);
                yield true;
            }
            case KeyActions.DEBUG_VIEW_BREAKPOINTS -> {
                closeOverlays.run();
                openBreakpoints();
                yield true;
            }
            case KeyActions.DEBUG_REMOVE_ALL_BREAKPOINTS -> {
                closeOverlays.run();
                removeAllBreakpoints();
                yield true;
            }
            case KeyActions.NEXT_PROBLEM -> {
                closeOverlays.run();
                moveToProblem(1);
                yield true;
            }
            case KeyActions.PREVIOUS_PROBLEM -> {
                closeOverlays.run();
                moveToProblem(-1);
                yield true;
            }
            case KeyActions.VCS_NEXT_CHANGE -> {
                closeOverlays.run();
                moveToChange(1);
                yield true;
            }
            case KeyActions.VCS_PREVIOUS_CHANGE -> {
                closeOverlays.run();
                moveToChange(-1);
                yield true;
            }
            case KeyActions.VCS_ROLLBACK_CHANGE -> {
                closeOverlays.run();
                rollbackChange();
                yield true;
            }
            case KeyActions.DUPLICATE_LINE -> {
                closeOverlays.run();
                duplicateLine();
                yield true;
            }
            case KeyActions.SELECT_ALL -> {
                closeOverlays.run();
                selectAll();
                yield true;
            }
            case KeyActions.EXTEND_SELECTION -> {
                closeOverlays.run();
                extendSelection();
                yield true;
            }
            case KeyActions.SHRINK_SELECTION -> {
                closeOverlays.run();
                shrinkSelection();
                yield true;
            }
            case KeyActions.TOGGLE_BOOKMARK -> {
                closeOverlays.run();
                toggleBookmark(false);
                yield true;
            }
            case KeyActions.TOGGLE_BOOKMARK_WITH_MNEMONIC -> {
                closeOverlays.run();
                toggleBookmark(true);
                yield true;
            }
            case KeyActions.SHOW_BOOKMARKS -> {
                closeOverlays.run();
                openBookmarks();
                yield true;
            }
            case KeyActions.ADD_TO_AGENT_CONTEXT -> {
                closeOverlays.run();
                addToAgentContext();
                yield true;
            }
            default -> false;
        };
    }

    private void moveToChange(int step) {
        if (editor == null) {
            host.status("No file is open");
            return;
        }
        editor.jumpToChange(step);
        host.status(editor.status());
    }

    private void rollbackChange() {
        if (editor == null) {
            host.status("No file is open");
            return;
        }
        editor.rollbackChangeAtCaret();
        host.status(editor.status());
    }

    private void moveToProblem(int step) {
        if (editor == null || editor.diagnostics().isEmpty()) {
            host.status("No problems in the active file");
            return;
        }
        int size = editor.diagnostics().size();
        int from = lastDiagnosticIndex;
        if (from < 0) {
            from = step > 0 ? -1 : size;
        }
        lastDiagnosticIndex = Math.floorMod(from + step, size);
        editor.jumpToDiagnostic(lastDiagnosticIndex);
        host.status(editor.status());
    }
}
