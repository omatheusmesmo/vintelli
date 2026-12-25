package dev.omatheusmesmo.vintelli.tui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.style.Style;
import dev.tamboui.text.Text;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import dev.tamboui.widgets.paragraph.Paragraph;

import jakarta.inject.Inject;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;

@Singleton
public final class StructureToolWindow implements ToolWindow {

    private static final String OUTLINE_GLYPH = "";

    private record VisibleSymbol(NavigationCapability.DocumentSymbol symbol, int depth) { }

    private final List<NavigationCapability> providers;
    private final BuiltinEditor editor;
    private final Provider<ShellThemes> themes;

    private final List<NavigationCapability.DocumentSymbol> roots = new ArrayList<>();
    private String activeFile = "";
    private String unavailableReason = null;
    private int selectedIndex = 0;
    private String filter = "";
    private int lastCaretLine = -1;
    private Consumer<NavigationCapability.DocumentSymbol> navigateHandler;
    private Consumer<Runnable> deliver;
    private volatile long lastRequest;
    private volatile boolean loading;
    private Rect lastArea = Rect.ZERO;
    private int scrollOffset;
    private int symbolRowOffset;

    @Inject
    public StructureToolWindow(jakarta.enterprise.inject.Instance<NavigationCapability> providers,
            BuiltinEditor editor, Provider<ShellThemes> themes) {
        this(toList(providers), editor, themes);
    }

    public StructureToolWindow(Provider<ShellThemes> themes) {
        this(List.of(), null, themes);
    }

    public StructureToolWindow(ShellThemes themes) {
        this(List.of(), null, () -> themes);
    }

    public StructureToolWindow(List<NavigationCapability> providers, BuiltinEditor editor, ShellThemes themes) {
        this(providers, editor, () -> themes);
    }

    public StructureToolWindow(List<NavigationCapability> providers, ShellThemes themes) {
        this(providers, null, () -> themes);
    }

    public StructureToolWindow(List<NavigationCapability> providers, Provider<ShellThemes> themes) {
        this(providers, null, themes);
    }

    public StructureToolWindow(NavigationCapability provider, BuiltinEditor editor, Provider<ShellThemes> themes) {
        this(provider == null ? List.of() : List.of(provider), editor, themes);
    }

    public StructureToolWindow(List<NavigationCapability> providers, BuiltinEditor editor, Provider<ShellThemes> themes) {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
        this.editor = editor;
        this.themes = themes;
    }

    private static List<NavigationCapability> toList(jakarta.enterprise.inject.Instance<NavigationCapability> instance) {
        List<NavigationCapability> result = new ArrayList<>();
        if (instance != null) {
            for (NavigationCapability provider : instance) {
                result.add(provider);
            }
        }
        return List.copyOf(result);
    }

    @Override
    public String id() {
        return "structure";
    }

    @Override
    public String title() {
        return "Structure";
    }

    @Override
    public char shortcut() {
        return '7';
    }

    @Override
    public int ordinal() {
        return 4;
    }

    @Override
    public String icon() {
        return OUTLINE_GLYPH;
    }

    @Override
    public Anchor anchor() {
        return Anchor.RIGHT;
    }

    @Override
    public boolean capturesInput() {
        return true;
    }

    @Override
    public boolean claimsQuitChord() {
        return false;
    }

    @Override
    public boolean handleKey(KeyEvent event) {
        if (Keys.is(event, KeyCode.BACKSPACE) && !filter.isEmpty()) {
            filter = filter.substring(0, filter.offsetByCodePoints(filter.length(), -1));
            selectedIndex = firstMatch();
            scrollOffset = 0;
            return true;
        }
        if (event.isTyping()) {
            filter += event.string();
            selectedIndex = firstMatch();
            scrollOffset = 0;
            return true;
        }
        List<VisibleSymbol> flattened = visibleSymbols();
        if (flattened.isEmpty()) {
            return false;
        }
        if (Keys.is(event, KeyCode.UP)) {
            selectedIndex = Math.max(0, selectedIndex - 1);
            keepSelectionVisible(flattened.size());
            return true;
        }
        if (Keys.is(event, KeyCode.DOWN)) {
            selectedIndex = Math.min(flattened.size() - 1, selectedIndex + 1);
            keepSelectionVisible(flattened.size());
            return true;
        }
        if (Keys.is(event, KeyCode.ENTER)) {
            if (navigateHandler != null && selectedIndex >= 0 && selectedIndex < flattened.size()) {
                navigateHandler.accept(flattened.get(selectedIndex).symbol());
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean handleMouse(MouseEvent event) {
        if (!inside(lastArea, event.x(), event.y())) {
            return false;
        }
        List<VisibleSymbol> rows = visibleSymbols();
        if (event.isScroll() && (event.kind() == MouseEventKind.SCROLL_UP
                || event.kind() == MouseEventKind.SCROLL_DOWN)) {
            if (rows.isEmpty() || event.y() < lastArea.y() + symbolRowOffset) {
                return false;
            }
            int direction = event.kind() == MouseEventKind.SCROLL_UP ? -1 : 1;
            scrollOffset = clamp(scrollOffset + direction * 3, 0, maxScroll(rows.size()));
            int viewport = symbolViewportHeight();
            if (viewport > 0) {
                selectedIndex = Math.clamp(selectedIndex, scrollOffset,
                        Math.min(rows.size() - 1, scrollOffset + viewport - 1));
            }
            return true;
        }
        if ((!event.isPress() && !event.isClick()) || !event.isLeftButton()) {
            return false;
        }
        int row = event.y() - lastArea.y() - symbolRowOffset + scrollOffset;
        if (row < scrollOffset || row >= rows.size() || row >= scrollOffset + symbolViewportHeight()) {
            return false;
        }
        selectedIndex = row;
        return true;
    }

    @Override
    public void render(Frame frame, Rect area) {
        refreshIfNeeded();
        lastArea = area;
        ShellThemes activeThemes = themes == null ? null : themes.get();
        Style contentStyle = activeThemes == null ? Style.EMPTY
                : activeThemes.resolver("tool-window").toStyle();
        List<VisibleSymbol> rows = visibleSymbols();
        List<String> lines = new ArrayList<>();
        if (!filter.isEmpty()) {
            lines.add("Filter: " + filter);
            symbolRowOffset = 1;
        } else {
            symbolRowOffset = 0;
        }
        if (unavailableReason != null) {
            lines.add(unavailableReason);
        } else if (roots.isEmpty()) {
            lines.add(loading ? "Loading symbols…" : "No symbols");
        } else if (rows.isEmpty()) {
            lines.add("No matching symbols");
        } else {
            selectedIndex = Math.clamp(selectedIndex, 0, rows.size() - 1);
            int viewport = symbolViewportHeight();
            scrollOffset = clamp(scrollOffset, 0, maxScroll(rows.size()));
            if (selectedIndex < scrollOffset) {
                scrollOffset = selectedIndex;
            } else if (selectedIndex >= scrollOffset + viewport) {
                scrollOffset = selectedIndex - viewport + 1;
            }
            for (int index = scrollOffset; index < Math.min(rows.size(), scrollOffset + viewport); index++) {
                VisibleSymbol row = rows.get(index);
                lines.add((index == selectedIndex ? "> " : "  ") + "  ".repeat(row.depth())
                        + row.symbol().name());
            }
        }
        Paragraph paragraph = Paragraph.builder()
                .text(Text.from(String.join("\n", lines)))
                .style(contentStyle)
                .build();
        frame.renderWidget(paragraph, area);
    }

    public List<NavigationCapability.DocumentSymbol> symbols() {
        return List.copyOf(roots);
    }

    public void setSymbols(List<NavigationCapability.DocumentSymbol> symbols) {
        lastRequest++;
        loading = false;
        roots.clear();
        if (symbols != null) {
            roots.addAll(symbols);
        }
        unavailableReason = null;
        selectedIndex = 0;
        filter = "";
        scrollOffset = 0;
    }

    public void setUnavailable(String reason) {
        lastRequest++;
        loading = false;
        roots.clear();
        unavailableReason = reason == null ? "LSP unavailable" : reason;
    }

    public void setActiveFile(Path file) {
        activeFile = file == null ? "" : file.toString();
        fetch();
    }

    public void setActiveFile(String file) {
        activeFile = file == null ? "" : file;
        fetch();
    }

    public void refresh() {
        String current = currentFile();
        if (!current.equals(activeFile)) {
            activeFile = current;
        }
        fetch();
    }

    public void setNavigateHandler(Consumer<NavigationCapability.DocumentSymbol> handler) {
        this.navigateHandler = handler;
    }

    /**
     * Hands work that finishes on a background thread back to the render thread. With it the outline request runs on
     * a virtual thread, so a language server that starts, syncs or answers slowly never holds the frame; without it
     * the request stays on the calling thread.
     *
     * @param deliver queues the update for the next render and asks for one
     */
    public void setDeliver(Consumer<Runnable> deliver) {
        this.deliver = deliver;
    }

    public NavigationCapability.DocumentSymbol selectedSymbol() {
        List<NavigationCapability.DocumentSymbol> flattened = flattened();
        if (flattened.isEmpty() || selectedIndex < 0 || selectedIndex >= flattened.size()) {
            return null;
        }
        return flattened.get(selectedIndex);
    }

    public int selectedIndex() {
        return selectedIndex;
    }

    public String status() {
        if (unavailableReason != null) {
            return unavailableReason;
        }
        return roots.size() + " symbols";
    }

    private String currentFile() {
        if (editor != null) {
            return editor.activeDocument().map(BuiltinEditor.DocumentView::file).orElse("");
        }
        return activeFile;
    }

    private void refreshIfNeeded() {
        String current = currentFile();
        if (!current.equals(activeFile)) {
            activeFile = current;
            fetch();
            lastCaretLine = -1;
        }
        if (editor != null) {
            editor.activeDocument().ifPresent(document -> {
                int line = document.line();
                if (line != lastCaretLine) {
                    lastCaretLine = line;
                    List<NavigationCapability.DocumentSymbol> symbols = flattened();
                    for (int index = 0; index < symbols.size(); index++) {
                        NavigationCapability.DocumentSymbol symbol = symbols.get(index);
                        if (symbol.startLine() <= line && line <= symbol.endLine()) {
                            selectedIndex = index;
                        }
                    }
                }
            });
        }
    }

    private void fetch() {
        roots.clear();
        unavailableReason = null;
        loading = false;
        if (activeFile.isBlank()) {
            unavailableReason = "No active file";
            return;
        }
        NavigationCapability provider = availableProvider();
        if (provider == null) {
            unavailableReason = providers.stream()
                    .map(NavigationCapability::health)
                    .filter(health -> health != null && !health.isAvailable())
                    .map(ProviderHealth::reason)
                    .findFirst().map(reason -> "LSP unavailable: " + reason)
                    .orElse("LSP unavailable: no navigation provider configured");
            return;
        }
        long request = ++lastRequest;
        Path file = Path.of(activeFile);
        if (deliver == null) {
            publish(request, symbolsOf(provider, file));
            return;
        }
        loading = true;
        Thread.ofVirtual().name("vintelli-structure-symbols").start(() -> {
            CapabilityResult<List<NavigationCapability.DocumentSymbol>> result = symbolsOf(provider, file);
            deliver.accept(() -> publish(request, result));
        });
    }

    private static CapabilityResult<List<NavigationCapability.DocumentSymbol>> symbolsOf(NavigationCapability provider,
            Path file) {
        try {
            return provider.documentSymbols(file);
        } catch (RuntimeException failure) {
            return CapabilityResult.failed(new CapabilityFailure("LSP unavailable", failure.getMessage()));
        }
    }

    private void publish(long request, CapabilityResult<List<NavigationCapability.DocumentSymbol>> result) {
        if (request != lastRequest) {
            return;
        }
        loading = false;
        if (result instanceof CapabilityResult.Ok<List<NavigationCapability.DocumentSymbol>> ok) {
            roots.addAll(ok.value());
            selectedIndex = 0;
        } else {
            unavailableReason = result.failureOf()
                    .map(failure -> failure.reason() + ": " + failure.detail())
                    .orElse("LSP unavailable");
        }
    }

    private NavigationCapability availableProvider() {
        for (NavigationCapability provider : providers) {
            if (provider != null && provider.health() != null
                    && provider.health().state() == ProviderHealth.State.AVAILABLE) {
                return provider;
            }
        }
        return null;
    }

    private List<NavigationCapability.DocumentSymbol> flattened() {
        return visibleSymbols().stream().map(VisibleSymbol::symbol).toList();
    }

    private List<VisibleSymbol> visibleSymbols() {
        List<VisibleSymbol> result = new ArrayList<>();
        String needle = filter.toLowerCase(Locale.ROOT);
        for (NavigationCapability.DocumentSymbol symbol : roots) {
            collectVisible(symbol, 0, needle, result);
        }
        return result;
    }

    private int firstMatch() {
        List<VisibleSymbol> rows = visibleSymbols();
        String needle = filter.toLowerCase(Locale.ROOT);
        for (int index = 0; index < rows.size(); index++) {
            if (matches(rows.get(index).symbol(), needle)) {
                return index;
            }
        }
        return 0;
    }

    private static boolean matches(NavigationCapability.DocumentSymbol symbol, String needle) {
        return needle.isEmpty() || symbol.name().toLowerCase(Locale.ROOT).contains(needle);
    }

    /** Keeps the symbols that match and the ones that enclose a match, so a result stays readable. */
    private static boolean collectVisible(NavigationCapability.DocumentSymbol symbol, int depth, String needle,
            List<VisibleSymbol> result) {
        int position = result.size();
        boolean encloses = false;
        for (NavigationCapability.DocumentSymbol child : symbol.children()) {
            encloses |= collectVisible(child, depth + 1, needle, result);
        }
        boolean kept = encloses || matches(symbol, needle);
        if (kept) {
            result.add(position, new VisibleSymbol(symbol, depth));
        }
        return kept;
    }

    private int symbolViewportHeight() {
        return Math.max(0, lastArea.height() - symbolRowOffset);
    }

    private int maxScroll(int size) {
        return Math.max(0, size - symbolViewportHeight());
    }

    private void keepSelectionVisible(int size) {
        int viewport = symbolViewportHeight();
        scrollOffset = clamp(scrollOffset, 0, maxScroll(size));
        if (selectedIndex < scrollOffset) {
            scrollOffset = selectedIndex;
        } else if (selectedIndex >= scrollOffset + viewport) {
            scrollOffset = Math.min(maxScroll(size), selectedIndex - viewport + 1);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private static boolean inside(Rect area, int x, int y) {
        return x >= area.x() && x < area.x() + area.width()
                && y >= area.y() && y < area.y() + area.height();
    }

    private static void flatten(NavigationCapability.DocumentSymbol symbol,
            List<NavigationCapability.DocumentSymbol> result) {
        result.add(symbol);
        for (NavigationCapability.DocumentSymbol child : symbol.children()) {
            flatten(child, result);
        }
    }

}
