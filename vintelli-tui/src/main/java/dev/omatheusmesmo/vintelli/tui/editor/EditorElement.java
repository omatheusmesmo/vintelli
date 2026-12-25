package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.ShellEditorPalette;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Severity;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.tui.Keys;
import dev.omatheusmesmo.vintelli.tui.VcsMarkers;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcon;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.css.cascade.CssStyleResolver;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.AnsiColor;
import dev.tamboui.style.Color;
import dev.tamboui.style.ColorConverter;
import dev.tamboui.style.Modifier;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;
import dev.tamboui.toolkit.Toolkit;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.toolkit.element.Size;
import dev.tamboui.toolkit.element.StyledElement;
import dev.tamboui.toolkit.elements.Column;
import dev.tamboui.toolkit.elements.Row;
import dev.tamboui.toolkit.elements.TextAreaElement;
import dev.tamboui.toolkit.elements.TextElement;
import dev.tamboui.toolkit.event.EventResult;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import dev.tamboui.widgets.Clear;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.BorderType;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.input.TextAreaState;
import dev.tamboui.widgets.paragraph.Paragraph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Toolkit view for the built-in editor. Calls into document state are serialized by its owner.
 *
 * <p>The gutter has one marker per row, and the first of these that applies is drawn: a breakpoint, the quick fix
 * hint, a diagnostic, a bookmark, then the navigation marker of an overridden or implemented declaration. A press on
 * a drawn navigation marker navigates; a press anywhere else in the gutter toggles a breakpoint.
 */
final class EditorElement implements Element {
    private static final String UNDERLINE = "━";
    private static final String UNDERLINE_ASCII = "-";
    private static final String OVERFLOW_LEFT = "«";
    private static final String OVERFLOW_LEFT_ASCII = "<";
    private static final String OVERFLOW = "»";
    private static final String OVERFLOW_ASCII = ">";
    private static final String CLOSE = "×";
    private static final String CLOSE_ASCII = "x";
    private static final String DIRTY_MARK = "●";
    private static final String DIRTY_MARK_ASCII = "*";
    private static final String AGENT_MARK = "✦";
    private static final String AGENT_MARK_ASCII = "+";
    private static final String AGENT_CHANGE_ROLE = "agent-change";
    private static final String LINE_NUMBER_ROLE = "editor-line-number";
    private static final String CURRENT_LINE_NUMBER_ROLE = "editor-line-number-current";
    private static final String VERIFIED_BREAKPOINT_ROLE = "editor-breakpoint-verified";
    private static final String PENDING_BREAKPOINT_ROLE = "editor-breakpoint-pending";
    private static final String REJECTED_BREAKPOINT_ROLE = "editor-breakpoint-rejected";
    private static final String LOGPOINT_ROLE = "editor-breakpoint-logpoint";
    private static final String DISABLED_BREAKPOINT_ROLE = "editor-breakpoint-disabled";
    private static final String EXECUTION_LINE_ROLE = "editor-execution-line";
    private static final String STEP_TARGET_ROLE = "smart-step-target";
    private static final String SELECTED_STEP_TARGET_ROLE = "smart-step-target-selected";
    private static final String CARET_ROLE = "editor-caret";
    private static final String MATCHED_BRACE_ROLE = "editor-matched-brace";
    private static final String STICKY_LINE_ROLE = "editor-sticky-line";
    private static final String STICKY_BORDER_ROLE = "editor-sticky-border";
    private static final int REVEAL_PASSES = 8;
    private static final String NAVIGATION_ROLE = "gutter-navigation";
    private static final String QUICK_FIX_ROLE = "editor-quick-fix";
    private static final String FOLDED_TEXT_ROLE = "folded-text";
    private static final int GUTTER_CHROME = 4;
    private static final String QUICK_FIX = "☼ ";
    private static final String QUICK_FIX_ASCII = "* ";
    private static final String BOOKMARK_ROLE = "editor-bookmark";
    private static final String BOOKMARK = "★";
    private static final String BOOKMARK_ASCII = "*";
    private static final List<String> TYPING_FOCUS_IDS = List.of(BuiltinEditor.TEXT_AREA_ID, "editor-panel", "editor-content");
    private static final int WHEEL_STEP = 3;
    private static final String MARKER = "■";
    private static final String MARKER_ASCII = "#";

    private final BuiltinEditor editor;
    private final TextAreaElement textArea = Toolkit.textArea();
    private final MenuAwareTextArea menuAwareTextArea;
    private final EditorTabBarElement tabBar = new EditorTabBarElement();
    private final EditorFind find = new EditorFind();
    private final EditorFindRow findRow = new EditorFindRow(find);
    private final DiffViewElement diffView;
    private Rect renderedArea = Rect.ZERO;
    private Rect bodyArea = Rect.ZERO;
    private Rect textBody = Rect.ZERO;
    private Rect barArea = Rect.ZERO;
    private EditorDocument dragDocument;
    private EditorDocument barDragDocument;
    private Rect caretCell;
    private Rect changePopupArea = Rect.ZERO;
    private int changeBarX = -1;
    private int foldColumnX = -1;
    private Rect stickyArea = Rect.ZERO;
    private List<DocumentSymbol> stickyHeaders = List.of();
    private final Map<Integer, GutterNavigationController.Marker> navigationMarkers = new HashMap<>();

    EditorElement(BuiltinEditor editor) {
        this.editor = editor;
        textArea.id(null).focusable(false);
        menuAwareTextArea = new MenuAwareTextArea();
        diffView = new DiffViewElement(editor);
    }

    void renderTabBar(Frame frame, Rect area, RenderContext context, boolean focused, String focusMark) {
        renderTabBar(frame, area, context, focused, focusMark, true);
    }

    void renderTabBar(Frame frame, Rect area, RenderContext context, boolean focused, String focusMark, boolean unicode) {
        FileIcons icons = editor.icons();
        boolean ascii = icons.mode() == IconMode.ASCII;
        List<EditorTabBarElement.Label> labels = new ArrayList<>();
        int selected = 0;
        List<BuiltinEditor.TabView> tabs = editor.tabs();
        EditorDocument active = editor.document();
        for (int index = 0; index < tabs.size(); index++) {
            BuiltinEditor.TabView tab = tabs.get(index);
            String name = fileName(tab.file());
            String vcs = editor.vcsState(tab.file()).map(state -> " " + VcsMarkers.of(state)).orElse("");
            String dirty = tab.dirty() ? " " + (ascii ? DIRTY_MARK_ASCII : DIRTY_MARK) : "";
            String agent = editor.hasAgentChanges(tab.file()) ? " " + (ascii || !unicode ? AGENT_MARK_ASCII : AGENT_MARK) : "";
            String problems = tab.active() && active != null
                    ? ErrorStripe.summary(active.diagnostics(), active.analysed(), ascii).map(text -> " " + text).orElse("")
                    : "";
            FileIcon icon = icons.iconFor(name, editor.javaKindOf(tab.file()));
            labels.add(new EditorTabBarElement.Label(icon.span(icons.mode()), name + vcs + dirty + agent + problems));
            if (tab.active()) {
                selected = index;
            }
        }
        for (DiffTab diff : editor.diffTabs()) {
            String name = diff.file().getFileName().toString();
            FileIcon icon = icons.iconFor(name);
            labels.add(new EditorTabBarElement.Label(icon.span(icons.mode()), diff.title(ascii)));
        }
        if (editor.activeDiffTab() != null) {
            selected = editor.selectedTab();
        }
        tabBar.update(labels, selected, focused, new EditorTabBarElement.Glyphs(focusMark,
                ascii ? UNDERLINE_ASCII : UNDERLINE,
                ascii ? OVERFLOW_LEFT_ASCII : OVERFLOW_LEFT,
                ascii ? OVERFLOW_ASCII : OVERFLOW,
                ascii || !unicode ? CLOSE_ASCII : CLOSE));
        tabBar.render(frame, area, context);
    }

    int tabAt(int x, int y) {
        return tabBar.tabAt(x, y);
    }

    int closeTabAt(int x, int y) {
        return tabBar.closeTabAt(x, y);
    }

    int anyTabAt(int x, int y) {
        return tabBar.anyTabAt(x, y);
    }

    boolean hoverTabBar(int x, int y) {
        return tabBar.hover(x, y);
    }

    private final class MenuAwareTextArea extends StyledElement<MenuAwareTextArea> {
        private MenuAwareTextArea() {
            id(BuiltinEditor.TEXT_AREA_ID).focusable().fill();
        }

        @Override
        protected void renderContent(Frame frame, Rect area, RenderContext context) {
            textBody = area;
            EditorDocument document = editor.document();
            if (document == null) {
                textArea.render(frame, area, context);
            } else {
                document.paintViewport(area.height(), () -> textArea.render(frame, area, context));
                findRow.paintMatches(frame.buffer(), area, document, context);
                paintUsages(frame.buffer(), area, document, context);
                paintLinks(frame.buffer(), area, document, context);
            }
            paintCaretRow(frame.buffer(), area);
            if (document != null) {
                paintFolds(frame.buffer(), area, document, context);
                paintStepTargets(frame.buffer(), area, document, context);
            }
            caretCell = caretCellOf(area);
            if (!find.isOpenOn(document) && TYPING_FOCUS_IDS.stream().anyMatch(context::isFocused)) {
                paintCaret(frame.buffer(), area, context);
            }
        }

        @Override
        public Size preferredSize(int width, int height, RenderContext context) {
            return textArea.preferredSize(width, height, context);
        }

        @Override
        public EventResult handleKeyEvent(KeyEvent event, boolean focused) {
            return EditorElement.this.handleKeyEvent(event, focused);
        }
    }

    private void observeChanges(EditorDocument document) {
        if (document != null) {
            editor.observeVcsChanges(document);
        }
    }

    private void observeFolding(EditorDocument document) {
        FoldingController folding = editor.folding();
        if (folding != null && document != null) {
            folding.observe(document);
        }
    }

    private void paintFolds(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        TextAreaState state = document.state();
        Style style = roleStyle(context, FOLDED_TEXT_ROLE);
        int end = Math.min(state.lineCount(), state.scrollRow() + area.height());
        for (int row = state.scrollRow(); row < end; row++) {
            FoldRegion region = document.foldOnViewRow(row);
            if (region == null) {
                continue;
            }
            String line = state.getLine(row);
            int from = Math.min(state.scrollCol(), line.length());
            int start = CharWidth.of(line.substring(from, Math.clamp(region.head(), from, line.length())));
            int stop = CharWidth.of(line.substring(from,
                    Math.clamp(region.head() + region.placeholder().length(), from, line.length())));
            int y = area.y() + row - state.scrollRow();
            for (int x = start; x < stop && x < area.width(); x++) {
                Cell cell = buffer.get(area.x() + x, y);
                buffer.set(area.x() + x, y, cell.patchStyle(style));
            }
        }
    }

    private Rect paintChangePopup(Buffer buffer, EditorDocument document, Rect area, RenderContext context) {
        VcsChangePopup.Model model = editor.changePopup();
        if (document == null || model == null || area.isEmpty()) {
            return Rect.ZERO;
        }
        Rect popup = VcsChangePopup.rect(area, model);
        VcsChangePopup.paint(buffer, popup, model, context);
        return popup;
    }

    private void observeUsages(EditorDocument document) {
        UsageHighlightController usages = editor.usageHighlights();
        if (usages != null) {
            usages.observe(document);
        }
    }

    private void paintUsages(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        UsageHighlightController usages = editor.usageHighlights();
        if (usages != null) {
            usages.paint(buffer, area, document, context);
        }
    }

    private void paintStepTargets(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        TextAreaState state = document.state();
        for (BuiltinEditor.StepTargetSpan span : editor.stepTargetSpans(document)) {
            int viewRow = document.viewRow(span.row());
            int screenRow = viewRow - state.scrollRow();
            if (screenRow < 0 || screenRow >= area.height()) {
                continue;
            }
            Style style = roleStyle(context, span.selected() ? SELECTED_STEP_TARGET_ROLE : STEP_TARGET_ROLE);
            String line = state.getLine(viewRow);
            int from = Math.clamp(state.scrollCol(), 0, line.length());
            int start = CharWidth.of(line.substring(from, Math.clamp(span.start(), from, line.length())));
            int end = CharWidth.of(line.substring(from, Math.clamp(span.end(), from, line.length())));
            for (int x = start; x < end && x < area.width(); x++) {
                Cell cell = buffer.get(area.x() + x, area.y() + screenRow);
                buffer.set(area.x() + x, area.y() + screenRow, cell.patchStyle(style));
            }
        }
    }

    int stepTargetAt(int x, int y) {
        EditorDocument document = editor.document();
        if (document == null || !textBody.contains(x, y)) {
            return -1;
        }
        TextPosition at = textPosition(document, x, y);
        int row = document.documentRow(at.row());
        return editor.stepTargetSpans(document).stream()
                .filter(span -> span.row() == row && at.column() >= span.start() && at.column() < span.end())
                .map(BuiltinEditor.StepTargetSpan::index).findFirst().orElse(-1);
    }

    private void paintLinks(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        LinkHoverController links = editor.linkHover();
        if (links != null) {
            links.paint(buffer, area, document, context);
        }
    }

    boolean hoverLink(MouseEvent event) {
        synchronized (editor) {
            LinkHoverController links = editor.linkHover();
            EditorDocument document = editor.document();
            if (links == null) {
                return false;
            }
            if (document == null || !LinkHoverController.ctrlOnly(event.modifiers())
                    || !textBody.contains(event.x(), event.y())) {
                return links.clear();
            }
            TextPosition at = textPosition(document, event.x(), event.y());
            if (document.foldPlaceholder(at.row(), at.column())) {
                return links.clear();
            }
            return links.pointerAt(document, document.documentRow(at.row()),
                    document.documentColumn(at.row(), at.column()));
        }
    }

    /**
     * The marker bar on the right edge of the body: one cell per body row, each showing the most severe marker of
     * the document rows it covers, with the viewport drawn as a lighter background behind those cells.
     */
    private final class MarkerBar extends StyledElement<MarkerBar> {
        private MarkerBar() {
            id("editor-marker-bar");
        }

        @Override
        protected void renderContent(Frame frame, Rect area, RenderContext context) {
            barArea = area;
            EditorDocument document = editor.document();
            if (document != null && !area.isEmpty()) {
                paintBar(frame.buffer(), area, document, context);
            }
        }

        @Override
        public Size preferredSize(int width, int height, RenderContext context) {
            return Size.of(1, height);
        }
    }

    private void paintBar(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        ShellEditorPalette palette = editor.palette();
        Color track = ColorConverter.INSTANCE.convert(palette.background()).orElse(null);
        Color thumb = ColorConverter.INSTANCE.convert(palette.selection()).orElse(null);
        ErrorStripe.Mark[] cells = ErrorStripe.bucket(document.lineCount(), area.height(), marks(document));
        int[] covered = viewportCells(document, area.height());
        String glyph = editor.icons().mode() == IconMode.ASCII ? MARKER_ASCII : MARKER;
        for (int cell = 0; cell < area.height(); cell++) {
            boolean inThumb = cell >= covered[0] && cell <= covered[1];
            Style style = Style.EMPTY;
            Color background = inThumb ? thumb : track;
            if (background != null) {
                style = style.bg(background);
            }
            String symbol = " ";
            if (cells[cell] != null) {
                symbol = glyph;
                style = style.patch(markerStyle(cells[cell].kind(), context));
            }
            buffer.setString(area.x(), area.y() + cell, symbol, style);
        }
    }

    private static Style markerStyle(ErrorStripe.Kind kind, RenderContext context) {
        return switch (kind) {
            case ERROR -> Style.EMPTY.fg(Color.ansi(AnsiColor.BRIGHT_RED));
            case WARNING -> Style.EMPTY.fg(Color.ansi(AnsiColor.BRIGHT_YELLOW));
            case SEARCH -> Style.EMPTY.fg(Color.ansi(AnsiColor.CYAN));
            case BREAKPOINT -> roleStyle(context, VERIFIED_BREAKPOINT_ROLE);
            case CHANGE -> Style.EMPTY.fg(Color.ansi(AnsiColor.BRIGHT_BLUE));
        };
    }

    private List<ErrorStripe.Mark> marks(EditorDocument document) {
        List<ErrorStripe.Mark> marks = new ArrayList<>();
        for (Diagnostic diagnostic : document.diagnostics()) {
            if (diagnostic.severity() == Severity.ERROR) {
                marks.add(new ErrorStripe.Mark(ErrorStripe.Kind.ERROR, diagnostic.startLine(), diagnostic.startColumn()));
            } else if (diagnostic.severity() == Severity.WARNING) {
                marks.add(new ErrorStripe.Mark(ErrorStripe.Kind.WARNING, diagnostic.startLine(), diagnostic.startColumn()));
            }
        }
        if (find.isOpenOn(document)) {
            for (EditorFind.Match match : find.matches()) {
                marks.add(new ErrorStripe.Mark(ErrorStripe.Kind.SEARCH, match.row(), match.column()));
            }
        }
        for (Integer row : editor.breakpoints(document).keySet()) {
            marks.add(new ErrorStripe.Mark(ErrorStripe.Kind.BREAKPOINT, row, 0));
        }
        for (Integer row : editor.vcsChangedRows(document)) {
            marks.add(new ErrorStripe.Mark(ErrorStripe.Kind.CHANGE, row, 0));
        }
        return marks;
    }

    private int[] viewportCells(EditorDocument document, int cellCount) {
        TextAreaState state = document.state();
        int last = Math.max(state.scrollRow(), Math.min(state.lineCount(), state.scrollRow() + textBody.height()) - 1);
        return ErrorStripe.thumb(document.documentRow(state.scrollRow()), document.documentRow(last),
                document.lineCount(), cellCount);
    }

    private void scrollToDocumentRow(EditorDocument document, int row) {
        int viewRow = document.shownRow(row);
        int top = ErrorStripe.topRowCentering(viewRow, textBody.height(), document.state().lineCount());
        document.scrollBy(top - document.scrollRow(), textBody.height());
    }

    private void pressBar(EditorDocument document, int y) {
        int cell = Math.clamp(y - barArea.y(), 0, barArea.height() - 1);
        ErrorStripe.Mark hit = ErrorStripe.bucket(document.lineCount(), barArea.height(), marks(document))[cell];
        if (hit != null) {
            document.goTo(hit.row(), hit.column());
            scrollToDocumentRow(document, hit.row());
            editor.requestFocus();
            return;
        }
        scrollToCell(document, cell);
        barDragDocument = document;
    }

    private void scrollToCell(EditorDocument document, int cell) {
        scrollToDocumentRow(document, ErrorStripe.rowAtCell(cell, document.lineCount(), barArea.height()));
    }

    private List<DocumentSymbol> pinnedHeaders(EditorDocument document, int bodyHeight) {
        StickyScopeController scopes = editor.stickyScopes();
        int limit = Math.min(editor.stickyLines(), bodyHeight - 1);
        if (scopes == null || limit <= 0) {
            return List.of();
        }
        return scopes.pinned(document, document.documentRow(document.scrollRow()), limit);
    }

    private void observeSymbols(EditorDocument document) {
        StickyScopeController scopes = editor.stickyScopes();
        if (scopes != null && document != null && editor.stickyLines() > 0) {
            scopes.observe(document);
        }
    }

    /**
     * Brings the caret into the body that remains under the pinned headers. Pinning headers shrinks the body and
     * scrolling changes which headers are pinned, so the reveal repeats until the number of pinned headers settles.
     */
    private List<DocumentSymbol> revealCaret(EditorDocument document, int bodyHeight, int codeWidth) {
        List<DocumentSymbol> headers = pinnedHeaders(document, bodyHeight);
        for (int pass = 0; pass < REVEAL_PASSES; pass++) {
            document.state().ensureCursorVisible(bodyHeight - headers.size(), codeWidth);
            List<DocumentSymbol> next = pinnedHeaders(document, bodyHeight);
            if (next.size() == headers.size()) {
                return next;
            }
            headers = next;
        }
        return headers;
    }

    private void jumpToStickyHeader(EditorDocument document, int y) {
        DocumentSymbol header = stickyHeaders.get(Math.clamp(y - stickyArea.y(), 0, stickyHeaders.size() - 1));
        document.goTo(header.selectionStartLine(), header.selectionStartColumn());
        editor.requestFocus();
    }

    /**
     * Paints the caret row across the whole text width, but only on cells that
     * still carry the plain editor background and are not reversed by the
     * selection: diagnostic backgrounds and the selection keep their own look.
     */
    private void paintCaretRow(Buffer buffer, Rect area) {
        EditorDocument document = editor.document();
        if (document == null || area.isEmpty()) {
            return;
        }
        TextAreaState state = document.state();
        int row = state.cursorRow() - state.scrollRow();
        if (row < 0 || row >= area.height()) {
            return;
        }
        ShellEditorPalette palette = editor.palette();
        Color caretRow = ColorConverter.INSTANCE.convert(palette.caretRow()).orElse(null);
        if (caretRow == null) {
            return;
        }
        Color plain = ColorConverter.INSTANCE.convert(palette.background()).orElse(null);
        int y = area.y() + row;
        for (int x = area.x(); x < area.right(); x++) {
            Cell cell = buffer.get(x, y);
            Style style = cell.style();
            Color background = style.bg().orElse(null);
            boolean selected = style.addModifiers().contains(Modifier.REVERSED);
            if (!selected && (background == null || background.equals(plain))) {
                buffer.set(x, y, cell.patchStyle(Style.EMPTY.bg(caretRow)));
            }
        }
    }

    /**
     * Paints the caret cell with the {@code editor-caret} role, using the same column
     * arithmetic as TamboUI's cursor path in clip mode. It runs after the caret row pass,
     * which would otherwise overwrite the caret cell. Cells outside the viewport get nothing.
     */
    private void paintCaret(Buffer buffer, Rect area, RenderContext context) {
        if (area.isEmpty()) {
            return;
        }
        TextAreaState state = textArea.getState();
        int row = state.cursorRow() - state.scrollRow();
        int column = caretColumn(state);
        if (row < 0 || row >= area.height() || column < 0 || column >= area.width()) {
            return;
        }
        int x = area.x() + column;
        int y = area.y() + row;
        buffer.set(x, y, buffer.get(x, y).patchStyle(caretStyle(context)));
    }

    private static int caretColumn(TextAreaState state) {
        int cursorCol = state.cursorCol();
        if (cursorCol < state.scrollCol()) {
            return -1;
        }
        String line = state.getLine(state.cursorRow());
        int from = Math.min(state.scrollCol(), line.length());
        int to = Math.min(cursorCol, line.length());
        return CharWidth.of(line.substring(from, to));
    }

    private static Style caretStyle(RenderContext context) {
        return Style.EMPTY.reversed().patch(roleStyle(context, CARET_ROLE));
    }

    private Rect caretCellOf(Rect area) {
        TextAreaState state = textArea.getState();
        int row = state.cursorRow() - state.scrollRow();
        int column = caretColumn(state);
        if (area.isEmpty() || row < 0 || row >= area.height() || column < 0 || column >= area.width()) {
            return null;
        }
        return new Rect(area.x() + column, area.y() + row, 1, 1);
    }

    /** The screen cell of the caret as the last frame drew it, empty when the caret was scrolled out of view. */
    Optional<Rect> caretCell() {
        return Optional.ofNullable(caretCell);
    }

    @Override public String id() { return "editor-content"; }
    @Override public boolean isFocusable() { return true; }
    @Override public Rect renderedArea() { return renderedArea; }
    @Override public Size preferredSize(int width, int height, RenderContext context) { return Size.of(width, height); }

    @Override public void render(Frame frame, Rect area, RenderContext context) {
        synchronized (editor) {
            EditorDocument document = editor.document();
            find.syncTo(document);
            observeUsages(document);
            observeChanges(document);
            observeSymbols(document);
            observeFolding(document);
            if (!area.equals(renderedArea)) {
                dragDocument = null;
                barDragDocument = null;
                if (document != null) { document.requestReveal(); }
            }
            renderedArea = area;
            textBody = Rect.ZERO;
            bodyArea = Rect.ZERO;
            barArea = Rect.ZERO;
            changeBarX = -1;
            navigationMarkers.clear();
            foldColumnX = -1;
            stickyArea = Rect.ZERO;
            stickyHeaders = List.of();
            Column column = Toolkit.column().id("editor-document");
            if (document == null && editor.activeDiffTab() != null) {
                column.add(diffView);
                column.add(Toolkit.text(editor.status()).length(1).id("editor-status"));
            } else if (document == null) {
                column.add(Toolkit.text("Open a file from Project or Go to File").fill());
            } else {
                Row body = Toolkit.row().fill();
                int gutterWidth = Integer.toString(document.lineCount()).length() + GUTTER_CHROME;
                boolean finding = find.isOpenOn(document);
                int bodyHeight = Math.max(0, area.height() - (finding ? 2 : 1));
                int codeWidth = Math.max(0, area.width() - gutterWidth);
                stickyHeaders = pinnedHeaders(document, bodyHeight);
                if (document.consumeReveal()) {
                    stickyHeaders = revealCaret(document, bodyHeight, codeWidth);
                }
                int sticky = stickyHeaders.size();
                int bodyRows = bodyHeight - sticky;
                stickyArea = new Rect(area.x(), area.y(), area.width(), sticky);
                bodyArea = new Rect(area.x(), area.y() + sticky, area.width(), bodyRows);
                changeBarX = bodyArea.x() + gutterWidth - 1;
                foldColumnX = bodyArea.x() + gutterWidth - 2;
                body.add(Toolkit.richText(gutter(document, bodyRows, gutterWidth, context))
                        .length(gutterWidth).id("editor-gutter"));
                document.highlighter().editorPalette(editor.palette());
                document.highlighter().setMatchedBraceStyle(roleStyle(context, MATCHED_BRACE_ROLE));
                document.highlighter().setCaret(document.state().cursorRow(), document.state().cursorCol());
                textArea.state(document.state()).highlighter(document.highlighter(), language(document.file().toString()))
                        .clip().fill();
                body.add(menuAwareTextArea);
                if (area.width() >= ErrorStripe.MIN_EDITOR_WIDTH && bodyHeight > 0) {
                    body.add(new MarkerBar().length(1));
                }
                if (sticky > 0) {
                    column.add(Toolkit.richText(StickyRows.of(document, stickyHeaders, area.width(), gutterWidth,
                            roleStyle(context, LINE_NUMBER_ROLE), roleStyle(context, STICKY_LINE_ROLE),
                            roleStyle(context, STICKY_BORDER_ROLE))).length(sticky).id("editor-sticky"));
                }
                column.add(body);
                if (finding) {
                    column.add(findRow);
                }
                TextElement statusLine = Toolkit.text(editor.status()).length(1);
                if (editor.closeConfirmationPending()) {
                    statusLine.id("editor-close-confirmation").focusable().onKeyEvent(key -> {
                        if (editor.answersCloseConfirmation(key)) {
                            return EventResult.UNHANDLED;
                        }
                        editor.handleKey(key);
                        return EventResult.HANDLED;
                    });
                } else {
                    statusLine.id("editor-status");
                }
                column.add(statusLine);
            }
            RenderContext renderContext = context == null ? DefaultRenderContext.createEmpty() : context;
            column.render(frame, area, renderContext);
            if (editor.closeConfirmationPending() && !area.isEmpty()) {
                renderCloseConfirmation(frame, area);
            }
            changePopupArea = paintChangePopup(frame.buffer(), document, bodyArea, renderContext);
            if (renderContext instanceof DefaultRenderContext drc) {
                String focusTarget = editor.consumeFocusRequest(drc.focusManager().focusedId());
                if (focusTarget != null) {
                    drc.focusManager().setFocus(focusTarget);
                }
            }
        }
    }

    private void renderCloseConfirmation(Frame frame, Rect area) {
        String prompt = editor.status();
        if (prompt == null || prompt.isBlank()) {
            prompt = "Discard unsaved changes? [y/N]";
        }
        if (area.width() < 14 || area.height() < 4) {
            Rect strip = new Rect(area.x(), area.y(), area.width(), 1);
            frame.renderWidget(Clear.INSTANCE, strip);
            frame.buffer().setString(area.x(), area.y(), CharWidth.substringByWidth(prompt, area.width()),
                    Style.EMPTY.bold());
            return;
        }
        int width = Math.min(Math.max(32, prompt.length() + 4), area.width() - 2);
        int innerWidth = Math.max(1, width - 2);
        List<Line> lines = wrapLines(prompt, innerWidth);
        int maxLines = Math.max(1, area.height() - 2);
        if (lines.size() > maxLines) {
            lines = lines.subList(0, maxLines);
        }
        int height = lines.size() + 2;
        Rect panel = new Rect(area.x() + (area.width() - width) / 2,
                area.y() + Math.max(0, (area.height() - height) / 2), width, height);
        frame.renderWidget(Clear.INSTANCE, panel);
        BorderType border = editor.icons().mode() == IconMode.ASCII ? BorderType.PLAIN : BorderType.ROUNDED;
        frame.renderWidget(Block.builder().title("Unsaved Changes").borders(Borders.ALL).borderType(border).build(),
                panel);
        Rect inner = new Rect(panel.x() + 1, panel.y() + 1, innerWidth, lines.size());
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(), inner);
    }

    private static List<Line> wrapLines(String text, int width) {
        List<Line> lines = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            String slice = CharWidth.substringByWidth(text.substring(start), width);
            if (slice.isEmpty()) {
                break;
            }
            int end = start + slice.length();
            if (end < text.length()) {
                int space = text.lastIndexOf(' ', end);
                if (space > start) {
                    end = space;
                }
            }
            lines.add(Line.from(Span.styled(text.substring(start, end).stripTrailing(), Style.EMPTY.bold())));
            start = end;
            while (start < text.length() && text.charAt(start) == ' ') {
                start++;
            }
        }
        if (lines.isEmpty()) {
            lines.add(Line.from(""));
        }
        return lines;
    }

    private Text gutter(EditorDocument document, int height, int width, RenderContext context) {
        Style number = roleStyle(context, LINE_NUMBER_ROLE);
        Style current = roleStyle(context, CURRENT_LINE_NUMBER_ROLE);
        int caret = document.state().cursorRow();
        Map<Integer, DebugCapability.SourceBreakpoint> breakpoints = editor.breakpoints(document);
        NavigableMap<Integer, FoldRegion> foldable = document.foldRegions();
        boolean ascii = editor.icons().mode() == IconMode.ASCII;
        boolean hintAllowed = !document.readOnly();
        List<Line> lines = new ArrayList<>();
        int first = document.state().scrollRow();
        int end = Math.min(document.state().lineCount(), first + height);
        GutterNavigationController navigation = editor.gutterNavigation();
        if (navigation != null) {
            navigation.observe(document, IntStream.range(first, Math.max(first, end)).map(document::documentRow)
                    .boxed().collect(Collectors.toSet()));
        }
        for (int row = first; row < end; row++) {
            boolean diagnostic = document.hasDiagnosticAt(row);
            boolean quickFixHint = hintAllowed && row == caret && document.hasDiagnosticAt(row, EditorElement::suggestsFix);
            var breakpoint = breakpoints.get(breakpointRow(document, breakpoints, row));
            String marker;
            Style markerStyle = Style.EMPTY;
            if (breakpoint != null) {
                switch (breakpoint.state()) {
                    case VERIFIED -> { marker = ascii ? "B " : "● "; markerStyle = roleStyle(context, VERIFIED_BREAKPOINT_ROLE); }
                    case REJECTED -> { marker = ascii ? "! " : "× "; markerStyle = roleStyle(context, REJECTED_BREAKPOINT_ROLE); }
                    default -> { marker = ascii ? "o " : "◌ "; markerStyle = roleStyle(context, PENDING_BREAKPOINT_ROLE); }
                }
                if (breakpoint.isLogpoint() && breakpoint.state() != DebugCapability.BreakpointState.REJECTED) {
                    marker = ascii ? "L " : "◆ ";
                    markerStyle = roleStyle(context, LOGPOINT_ROLE);
                } else if (!breakpoint.condition().isEmpty()) {
                    marker = marker.charAt(0) + "?";
                } else if (!breakpoint.hitCondition().isEmpty()) {
                    marker = marker.charAt(0) + "#";
                }
                if (!breakpoint.enabled()) {
                    markerStyle = roleStyle(context, DISABLED_BREAKPOINT_ROLE);
                }
            } else if (quickFixHint) {
                marker = ascii ? QUICK_FIX_ASCII : QUICK_FIX;
                markerStyle = roleStyle(context, QUICK_FIX_ROLE);
            } else {
                Optional<Bookmark> bookmark = diagnostic ? Optional.empty()
                        : editor.bookmarkAt(document.file(), document.documentRow(row));
                if (diagnostic) {
                    marker = "! ";
                } else if (bookmark.isPresent()) {
                    marker = bookmarkMarker(bookmark.get(), ascii);
                    markerStyle = roleStyle(context, BOOKMARK_ROLE);
                } else {
                    Optional<GutterNavigationController.Marker> target = navigation == null ? Optional.empty()
                            : navigation.marker(document, document.documentRow(row));
                    if (target.isPresent()) {
                        marker = target.get().glyph(ascii) + " ";
                        markerStyle = roleStyle(context, NAVIGATION_ROLE);
                        navigationMarkers.put(row - first, target.get());
                    } else {
                        marker = "  ";
                    }
                }
            }
            boolean executing = editor.executionLine(document, document.documentRow(row), document.lastDocumentRow(row));
            if (executing) marker = marker.substring(0, 1) + (ascii ? ">" : "▶");
            String digits = Integer.toString(document.documentRow(row) + 1);
            String padding = " ".repeat(width - GUTTER_CHROME - digits.length());
            int documentRow = document.documentRow(row);
            Optional<LineHunks.Kind> agentChange = editor.agentChangeKindAt(document, documentRow);
            Optional<LineHunks.Kind> change = agentChange.or(() -> editor.vcsChangeKindAt(document, documentRow));
            String bar = change.map(kind -> VcsChanges.glyph(kind, ascii)).orElse(" ");
            Style barStyle = change.map(kind -> roleStyle(context,
                    agentChange.isPresent() ? AGENT_CHANGE_ROLE : VcsChanges.role(kind))).orElse(Style.EMPTY);
            lines.add(Line.from(Span.styled(marker.substring(0, 1), markerStyle),
                    Span.styled(marker.substring(1), executing ? roleStyle(context, EXECUTION_LINE_ROLE) : markerStyle),
                    Span.styled(padding + digits, row == caret ? current : number),
                    Span.styled(foldGlyph(document, foldable, documentRow, ascii), number),
                    Span.styled(bar, barStyle)));
        }
        return Text.from(lines);
    }

    private static String foldGlyph(EditorDocument document, NavigableMap<Integer, FoldRegion> foldable, int row,
            boolean ascii) {
        if (document.isFolded(row)) {
            return ascii ? "+" : "\u25b8";
        }
        if (foldable.containsKey(row)) {
            return ascii ? "-" : "\u25be";
        }
        return " ";
    }

    /** The row of the breakpoint a view row shows: the first one among the document rows it stands for. */
    private static int breakpointRow(EditorDocument document,
            Map<Integer, DebugCapability.SourceBreakpoint> breakpoints, int viewRow) {
        int first = document.documentRow(viewRow);
        int last = document.lastDocumentRow(viewRow);
        return last == first ? first : breakpoints.keySet().stream()
                .filter(row -> row >= first && row <= last)
                .min(Integer::compareTo).orElse(first);
    }

    private static String bookmarkMarker(Bookmark bookmark, boolean ascii) {
        if (bookmark.hasMnemonic()) {
            return bookmark.mnemonic() + " ";
        }
        return (ascii ? BOOKMARK_ASCII : BOOKMARK) + " ";
    }

    private static boolean suggestsFix(Diagnostic value) {
        return value.severity() == Severity.ERROR || value.severity() == Severity.WARNING;
    }

    static Style roleStyle(RenderContext context, String role) {
        return context.resolveStyle(role, role).map(CssStyleResolver::toStyle).orElse(Style.EMPTY);
    }

    private static String fileName(String file) {
        String normalized = file.replace('\\', '/');
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    private static String language(String file) {
        int dot = file.lastIndexOf('.');
        return dot < 0 ? "text" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    boolean handleMouse(MouseEvent event) {
        synchronized (editor) {
            EditorDocument document = editor.document();
            if (document == null || dragDocument != null && dragDocument != document) {
                dragDocument = null;
                return false;
            }
            if (event.isPress() && event.isLeftButton() && changePopupArea.contains(event.x(), event.y())) {
                VcsChangePopup.actionAt(changePopupArea, event.x(), event.y()).ifPresent(editor::changePopupAction);
                return true;
            }
            if (event.isPress() && event.isLeftButton() && editor.changePopupOpen()) {
                editor.closeChangePopup();
            }
            if (barDragDocument != null) {
                if (barDragDocument != document || event.isRelease()) {
                    barDragDocument = null;
                    return true;
                }
                if (event.kind() == MouseEventKind.DRAG && event.isLeftButton()) {
                    scrollToCell(document, Math.clamp(event.y() - barArea.y(), 0, barArea.height() - 1));
                    return true;
                }
                barDragDocument = null;
            }
            if (dragDocument != null) {
                if (event.isRelease()) {
                    dragDocument = null;
                    return true;
                }
                if (event.kind() == MouseEventKind.DRAG && event.isLeftButton()) {
                    scrollDragEdge(document, event.y());
                    TextPosition at = textPosition(document, event.x(), event.y());
                    document.pointerDrag(at.row(), at.column());
                    return true;
                }
                dragDocument = null;
            }
            if (event.isPress() && event.isLeftButton() && stickyArea.contains(event.x(), event.y())) {
                jumpToStickyHeader(document, event.y());
                return true;
            }
            if (event.isPress() && event.isLeftButton() && barArea.contains(event.x(), event.y())) {
                pressBar(document, event.y());
                return true;
            }
            if (event.isPress() && event.isLeftButton() && event.x() == changeBarX && bodyArea.contains(event.x(), event.y())) {
                int row = Math.clamp(document.state().scrollRow() + event.y() - bodyArea.y(), 0,
                        document.state().lineCount() - 1);
                if (editor.agentChangeKindAt(document, document.documentRow(row)).isPresent()) {
                    return true;
                }
                if (editor.openChangePopupAt(document.documentRow(row))) {
                    editor.requestFocus();
                    return true;
                }
            }
            if (event.isPress() && event.isLeftButton() && event.x() == bodyArea.x()
                    && bodyArea.contains(event.x(), event.y())) {
                GutterNavigationController.Marker marker = navigationMarkers.get(event.y() - bodyArea.y());
                if (marker != null) {
                    editor.gutterNavigation().open(marker);
                    return true;
                }
            }
            if (event.isPress() && event.isLeftButton() && bodyArea.contains(event.x(), event.y())
                    && event.x() < textBody.x()) {
                int row = Math.clamp(document.state().scrollRow() + event.y() - bodyArea.y(), 0,
                        document.state().lineCount() - 1);
                if (event.x() == foldColumnX) {
                    if (document.toggleFoldAt(document.documentRow(row))) {
                        editor.changed();
                        editor.requestFocus();
                    }
                    return true;
                }
                editor.toggleBreakpoint(breakpointRow(document, editor.breakpoints(document), row));
                return true;
            }
            if (event.isPress() && event.isLeftButton() && textBody.contains(event.x(), event.y())) {
                TextPosition at = textPosition(document, event.x(), event.y());
                FoldRegion region = document.foldOnViewRow(at.row());
                if (region != null && at.column() >= region.head()
                        && at.column() < region.head() + region.placeholder().length()) {
                    document.toggleFoldAt(region.start());
                    editor.changed();
                    editor.requestFocus();
                    return true;
                }
                document.pointerPress(at.row(), at.column());
                dragDocument = document;
                editor.requestFocus();
                return true;
            }
            if (event.isScroll() && (bodyArea.contains(event.x(), event.y()) || stickyArea.contains(event.x(), event.y()))) {
                if (event.kind() == MouseEventKind.SCROLL_UP) {
                    document.scrollBy(-WHEEL_STEP, textBody.height());
                    return true;
                }
                if (event.kind() == MouseEventKind.SCROLL_DOWN) {
                    document.scrollBy(WHEEL_STEP, textBody.height());
                    return true;
                }
            }
            return false;
        }
    }

    private void scrollDragEdge(EditorDocument document, int y) {
        int rows = dragScrollRows(y, textBody);
        if (rows != 0) {
            document.scrollBy(rows, textBody.height());
        }
    }

    /**
     * The document rows to scroll for a drag event at {@code y}: one row up above the text area,
     * one row down below it, and none inside it. {@link EditorDocument#scrollBy} clamps at both ends.
     */
    static int dragScrollRows(int y, Rect body) {
        if (body.isEmpty()) {
            return 0;
        }
        if (y < body.y()) {
            return -1;
        }
        return y >= body.bottom() ? 1 : 0;
    }

    void cancelPointer() {
        dragDocument = null;
        barDragDocument = null;
    }

    /**
     * Places the caret at the text cell under a press without starting a drag selection, for a gesture that acts on
     * the symbol there.
     *
     * @return true when the press is over the document text
     */
    boolean placeCaret(MouseEvent event) {
        synchronized (editor) {
            EditorDocument document = editor.document();
            if (document == null || !event.isPress() || !textBody.contains(event.x(), event.y())) {
                return false;
            }
            TextPosition at = textPosition(document, event.x(), event.y());
            document.pointerPress(at.row(), at.column());
            dragDocument = null;
            editor.requestFocus();
            return true;
        }
    }

    void openFind(EditorDocument document) {
        find.open(document);
    }

    void closeFind() {
        find.close();
    }

    boolean findOpenOn(EditorDocument document) {
        return document != null && find.isOpenOn(document);
    }

    /** The view row and character column under a screen cell, clamped to the visible text area. */
    private TextPosition textPosition(EditorDocument document, int x, int y) {
        TextAreaState state = document.state();
        int screenRow = Math.clamp(y - textBody.y(), 0, Math.max(0, textBody.height() - 1));
        int row = Math.clamp(state.scrollRow() + screenRow, 0, state.lineCount() - 1);
        int cell = Math.clamp(x - textBody.x(), 0, Math.max(0, textBody.width() - 1));
        return new TextPosition(row, TextCellMap.charColumnAt(state.getLine(row), state.scrollCol(), cell));
    }

    private record TextPosition(int row, int column) {
    }

    @Override public EventResult handleKeyEvent(KeyEvent event, boolean focused) {
        synchronized (editor) {
            editor.clearLinkHover();
            if (Keys.is(event, KeyCode.TAB) && editor.stepTargetKey(event)) {
                return EventResult.HANDLED;
            }
            if (editor.answersCloseConfirmation(event)) {
                return EventResult.UNHANDLED;
            }
            if (editor.completionTakesKey(event)) { return EventResult.UNHANDLED; }
            if (editor.quickDocumentationTakesKey(event)) { return EventResult.UNHANDLED; }
            if (editor.menuNavigationActive() || editor.overlayInputActive()) { return EventResult.UNHANDLED; }
            if (editor.activeDiffTab() != null) { return diffView.handleKeyEvent(event, focused); }
            if (editor.handleChangePopupKey(event)) { return EventResult.HANDLED; }
            if (reserved(event)) { return EventResult.UNHANDLED; }
            EditorDocument document = editor.document();
            if (document == null) { return EventResult.UNHANDLED; }
            if (find.isOpenOn(document)) {
                if (Keys.is(event, KeyCode.ESCAPE)) { editor.closeFind(); } else { findRow.handleKeyEvent(event, focused); }
                return EventResult.HANDLED;
            }
            // Bind the current document on the input path too; events can arrive
            // before the first render or immediately after a tab switch.
            textArea.state(document.state());
            document.requestReveal();
            if (EditorSelectionKeys.handleClipboardChord(event, editor.keymap(), document, editor)) {
                return EventResult.HANDLED;
            }
            if (EditorSelectionKeys.selectsAll(event, editor.keymap())) {
                editor.selectAll();
                return EventResult.HANDLED;
            }
            if (EditorSelectionKeys.extendsSelection(event)) {
                extendSelection(document, event, focused);
                editor.changed();
                return EventResult.HANDLED;
            }
            if (EditorSelectionKeys.movesCaretByPage(event)) {
                document.pageCaret(Keys.is(event, KeyCode.PAGE_DOWN), caretPageRows());
                caretKeyHandled(event);
                return EventResult.HANDLED;
            }
            if (EditorSelectionKeys.movesToTextEdge(event)) {
                if (Keys.is(event, KeyCode.END)) {
                    document.goToTextEnd();
                } else {
                    document.goToTextStart();
                }
                caretKeyHandled(event);
                return EventResult.HANDLED;
            }
            if (EditorSelectionKeys.editsText(event)) {
                document.unfoldForEdit();
                textArea.state(document.state());
            }
            int rowBefore = document.row();
            int columnBefore = document.column();
            boolean hadSelection = document.hasSelection();
            boolean removesSelection = hadSelection && EditorSelectionKeys.removesOnly(event);
            boolean replacesSelection = hadSelection && EditorSelectionKeys.replacesSelection(event);
            EventResult[] resultHolder = { EventResult.UNHANDLED };
            document.mutate(() -> {
                if (removesSelection || replacesSelection) {
                    document.deleteSelectionWithinEdit();
                    textArea.state(document.state());
                }
                // The widget edits TextAreaState directly, so wrap the event itself
                // to keep undo history and diagnostic locations in sync.
                resultHolder[0] = removesSelection ? EventResult.HANDLED
                        : textArea.handleKeyEvent(Keys.mainKey(event), focused);
            });
            boolean handled = resultHolder[0].isHandled();
            if (rowBefore != document.row() || columnBefore != document.column()) {
                document.dropPointerSelection();
            }
            if (handled) {
                editor.changed();
                editor.completionKeyHandled(event);
                editor.quickDocumentationKeyHandled();
            }
            return handled ? EventResult.HANDLED : EventResult.UNHANDLED;
        }
    }

    private void extendSelection(EditorDocument document, KeyEvent event, boolean focused) {
        if (Keys.is(event, KeyCode.PAGE_UP) || Keys.is(event, KeyCode.PAGE_DOWN)) {
            document.extendSelectionByPage(Keys.is(event, KeyCode.PAGE_DOWN), Math.max(1, textBody.height()));
        } else {
            document.extendSelection(() -> textArea.handleKeyEvent(Keys.mainKey(event), focused));
        }
    }

    private int caretPageRows() {
        return Math.max(1, textBody.height() - 1);
    }

    private void caretKeyHandled(KeyEvent event) {
        editor.changed();
        editor.completionKeyHandled(event);
        editor.quickDocumentationKeyHandled();
    }

    private static boolean reserved(KeyEvent event) {
        if (event.hasAlt()) { return true; }
        if (event.hasCtrl() && "szg yf bwopd".replace(" ", "").indexOf(Character.toLowerCase(event.character())) >= 0) { return true; }
        return Keys.is(event, KeyCode.F1) || Keys.is(event, KeyCode.F2) || Keys.is(event, KeyCode.F4) || Keys.is(event, KeyCode.F8)
                || Keys.is(event, KeyCode.F10) || Keys.is(event, KeyCode.F12);
    }
}
