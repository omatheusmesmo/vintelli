package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.CompletionCapability.Replacement;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability.FoldRange;
import dev.tamboui.widgets.input.TextAreaState;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** One document owns its cursor, undo history and highlighting cache. Guarded by BuiltinEditor. */
public final class EditorDocument {
    private static final int HISTORY_LIMIT = 200;
    private record Revision(String text, int row, int column, List<Diagnostic> diagnostics,
            Map<Integer, DebugCapability.SourceBreakpoint> breakpoints, NavigableMap<Integer, Bookmark> bookmarks) {}

    /**
     * Breakpoints and bookmarks of this document's file, kept with the undo history: every edit shifts them,
     * and each revision restores the set it was recorded with.
     */
    interface Breakpoints {
        Breakpoints NONE = new Breakpoints() {
            @Override public Map<Integer, DebugCapability.SourceBreakpoint> snapshot() { return Map.of(); }
            @Override public void restore(Map<Integer, DebugCapability.SourceBreakpoint> snapshot) { }
            @Override public void edited(String before, String after) { }
        };

        Map<Integer, DebugCapability.SourceBreakpoint> snapshot();
        void restore(Map<Integer, DebugCapability.SourceBreakpoint> snapshot);
        void edited(String before, String after);

        default NavigableMap<Integer, Bookmark> bookmarkSnapshot() { return new TreeMap<>(); }
        default void restoreBookmarks(NavigableMap<Integer, Bookmark> snapshot) { }
    }

    private final Path file;
    private final TextAreaState state;
    private final EditorSyntaxHighlighter highlighter = new EditorSyntaxHighlighter();
    private final Deque<Revision> undo = new ArrayDeque<>();
    private final Deque<Revision> redo = new ArrayDeque<>();
    private final String newline;
    private String savedText;
    /** Exact on-disk contents last opened/saved; null means this is a recovered missing file. */
    private String savedDiskText;
    private List<Diagnostic> diagnostics = List.of();
    private boolean analysed;
    private Breakpoints breakpoints = Breakpoints.NONE;
    /**
     * While something is folded, {@code view} is the widget-facing copy of {@code state} with each folded region
     * replaced by one row, and {@code layout} maps between the two.
     */
    private final NavigableMap<Integer, FoldRegion> folded = new TreeMap<>();
    private final FoldScanner foldScanner = new FoldScanner();
    private FoldLayout layout;
    private TextAreaState view;
    private String[] viewLines;
    private int placedViewRow;
    private int placedViewColumn;
    private NavigableMap<Integer, FoldRegion> regions;
    private long regionsVersion;
    private List<FoldRange> serverRanges = List.of();
    private long serverVersion = -1;
    /** Bumped on every change of the text, so fold regions are found once per text. */
    private long version;
    /** Pointer and keyboard selection in document rows and columns; null when nothing is selected. */
    private SelectionCursor selection;
    /** Set when the caret moved or the text changed, so the next frame brings the caret into view. */
    private boolean revealPending = true;
    private final SelectionExpansion expansion = new SelectionExpansion();
    /** Bumped on every edit, undo, redo, save and recovery, so the dirty answer is reused while it stays the same. */
    private long textRevision;
    private long dirtyRevision = -1;
    private boolean dirtyAnswer;
    private int textReads;

    EditorDocument(Path file, String text) {
        this(file, text, text.replace("\r\n", "\n"));
    }

    EditorDocument(Path file, String text, String savedText) {
        this.file = file;
        newline = text.contains("\r\n") ? "\r\n" : "\n";
        this.savedText = savedText;
        savedDiskText = savedText == null ? null : text;
        state = new TextAreaState(text.replace("\r\n", "\n"));
    }

    public Path file() { return file; }
    public String text() {
        textReads++;
        return state.text();
    }
    public int row() { return state.cursorRow(); }
    public int column() { return state.cursorCol(); }
    public String lineSeparator() { return newline; }

    public boolean dirty() {
        if (dirtyRevision != textRevision) {
            dirtyAnswer = savedText == null || !savedText.equals(text());
            dirtyRevision = textRevision;
        }
        return dirtyAnswer;
    }

    /** Changes with every edit, undo, redo, save and recovery, so an answer can be tied to the text it was for. */
    long textRevision() { return textRevision; }

    /** Number of times the full text was materialised; a dirty check on an unchanged document adds none. */
    int textReads() { return textReads; }
    public List<Diagnostic> diagnostics() { return diagnostics; }
    /** True once a diagnostics provider reported on this file, so an empty list means clean rather than unknown. */
    boolean analysed() { return analysed; }
    TextAreaState state() { return view != null ? view : state; }
    public int lineCount() { return state.lineCount(); }
    public boolean importsFolded() {
        return folded.values().stream().anyMatch(region -> region.kind() == FoldRegion.Kind.IMPORTS);
    }

    int documentRow(int viewRow) { return layout == null ? viewRow : layout.toDocument(viewRow); }

    /** The view row that shows a document row, or -1 when folding hides it. */
    int viewRow(int documentRow) {
        if (layout == null) { return documentRow; }
        FoldRegion region = layout.covering(documentRow);
        return region == null || documentRow == region.start() && region.head() > 0 ? layout.toView(documentRow) : -1;
    }

    /** The view row that shows a document row or the placeholder that stands for it. */
    int shownRow(int documentRow) { return layout == null ? documentRow : layout.toView(documentRow); }

    int documentColumn(int viewRow, int viewColumn) {
        return layout == null ? viewColumn : layout.documentPoint(viewRow, viewColumn)[1];
    }

    /** The folded region drawn on a view row, or null. */
    FoldRegion foldOnViewRow(int viewRow) { return layout == null ? null : layout.at(viewRow); }

    /** Whether a view position lies on a placeholder or on the text that follows it on the folded row. */
    boolean foldPlaceholder(int viewRow, int viewColumn) {
        FoldRegion region = foldOnViewRow(viewRow);
        return region != null && viewColumn >= region.head();
    }

    /** The last document row that a view row stands for. */
    int lastDocumentRow(int viewRow) {
        FoldRegion region = foldOnViewRow(viewRow);
        return region == null ? documentRow(viewRow) : region.end();
    }

    boolean hasDiagnosticAt(int viewRow) {
        return hasDiagnosticAt(viewRow, value -> true);
    }

    boolean hasDiagnosticAt(int viewRow, Predicate<Diagnostic> matching) {
        int first = documentRow(viewRow);
        int last = lastDocumentRow(viewRow);
        return diagnostics.stream().filter(matching)
                .anyMatch(value -> value.startLine() >= first && value.startLine() <= last);
    }

    long version() { return version; }

    /** The foldable regions of the text, keyed by their first row. */
    NavigableMap<Integer, FoldRegion> foldRegions() {
        if (regions == null || regionsVersion != version) {
            String name = file.getFileName().toString();
            regions = foldScanner.scan(state.text(), name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT),
                    serverVersion == version ? serverRanges : List.of());
            regionsVersion = version;
        }
        return regions;
    }

    /** Takes the ranges a language server answered for the text of {@code answeredVersion}. */
    void serverFolds(List<FoldRange> ranges, long answeredVersion) {
        if (answeredVersion != version) { return; }
        serverRanges = List.copyOf(ranges);
        serverVersion = answeredVersion;
        regions = null;
    }

    boolean isFolded(int documentRow) { return folded.containsKey(documentRow); }

    /** Folds or unfolds the region that starts on a document row. */
    boolean toggleFoldAt(int documentRow) {
        if (folded.containsKey(documentRow)) {
            return refolded(() -> folded.remove(documentRow) != null);
        }
        FoldRegion region = foldRegions().get(documentRow);
        return region != null && refolded(() -> folded.put(documentRow, region) == null);
    }

    /** Folds the innermost open region around the caret. */
    boolean foldAtCaret() {
        int row = row();
        Optional<FoldRegion> innermost = foldRegions().headMap(row, true).descendingMap().values().stream()
                .filter(region -> region.end() >= row && !folded.containsKey(region.start()))
                .findFirst();
        return innermost.isPresent()
                && refolded(() -> folded.put(innermost.get().start(), innermost.get()) == null);
    }

    boolean unfoldAtCaret() {
        int row = row();
        Optional<FoldRegion> shown = folded.values().stream()
                .filter(region -> region.start() <= row && region.end() >= row)
                .findFirst();
        return shown.isPresent() && refolded(() -> folded.remove(shown.get().start()) != null);
    }

    boolean foldAll() {
        NavigableMap<Integer, FoldRegion> all = foldRegions();
        return !all.isEmpty() && refolded(() -> {
            folded.putAll(all);
            return true;
        });
    }

    boolean unfoldAll() {
        return !folded.isEmpty() && refolded(() -> {
            folded.clear();
            return true;
        });
    }

    /** Collapses the import block when expanded and expands it when collapsed; false when there is nothing to collapse. */
    boolean toggleImportFold() {
        if (importsFolded()) {
            return refolded(() -> folded.values().removeIf(region -> region.kind() == FoldRegion.Kind.IMPORTS));
        }
        Optional<FoldRegion> imports = foldRegions().values().stream()
                .filter(region -> region.kind() == FoldRegion.Kind.IMPORTS).findFirst();
        return imports.isPresent()
                && refolded(() -> folded.put(imports.get().start(), imports.get()) == null);
    }

    /**
     * Unfolds a folded block before a key edits the source text its row shows, so the edit applies to it. A key on a
     * placeholder is not an edit of the text: it unfolds the region and is discarded.
     */
    void unfoldForEdit() {
        if (view == null) { return; }
        FoldRegion region = layout.at(view.cursorRow());
        if (region == null || region.kind() != FoldRegion.Kind.BLOCK) { return; }
        int column = view.cursorCol();
        int end = region.head() + region.placeholder().length();
        if (column <= region.head() || column > end) {
            refolded(() -> folded.remove(region.start()) != null);
        }
    }

    /**
     * Changes the set of folded regions as a user command: the viewport keeps its first row, and a caret that the
     * change hides moves to the first row of the region.
     */
    private boolean refolded(BooleanSupplier change) {
        int top = documentRow(state().scrollRow());
        if (!change.getAsBoolean()) { return false; }
        expansion.clear();
        clearSelection();
        folded.values().stream().filter(region -> region.hides(row(), column())).findFirst().ifPresent(region ->
                place(state, region.start(), Math.min(region.head(), state.getLine(region.start()).length())));
        rebuildView();
        TextAreaState shown = state();
        shown.scrollUp(shown.scrollRow());
        shown.scrollDown(shownRow(top), 1);
        revealPending = true;
        return true;
    }

    private void rebuildView() {
        if (folded.isEmpty()) {
            layout = null;
            view = null;
            viewLines = null;
        } else {
            layout = new FoldLayout(folded.values());
            viewLines = layout.view(state.text().split("\n", -1)).toArray(String[]::new);
            view = new TextAreaState(String.join("\n", viewLines));
            place(view, layout.toView(row()), layout.viewColumn(row(), column()));
            rememberViewCaret();
        }
        pushSelection();
        paintDiagnostics();
    }

    private void rememberViewCaret() {
        placedViewRow = view.cursorRow();
        placedViewColumn = view.cursorCol();
    }

    /** Runs a change of the full text that is made outside the widget, and keeps the regions it leaves untouched folded. */
    private void rewrite(Runnable change) {
        String before = state.text();
        selection = null;
        layout = null;
        view = null;
        change.run();
        shiftFolds(before, state.text());
        rebuildView();
    }

    private void shiftFolds(String before, String after) {
        if (folded.isEmpty()) { return; }
        if (!before.equals(after)) {
            String[] old = before.split("\n", -1);
            String[] updated = after.split("\n", -1);
            int prefix = commonPrefix(old, updated);
            int oldEnd = old.length - commonSuffix(old, updated, prefix);
            int delta = updated.length - old.length;
            List<FoldRegion> kept = new ArrayList<>();
            for (FoldRegion region : folded.values()) {
                if (region.end() < prefix) {
                    kept.add(region);
                } else if (region.start() >= oldEnd) {
                    kept.add(region.shifted(delta));
                }
            }
            folded.clear();
            kept.forEach(region -> folded.put(region.start(), region));
        }
        folded.values().removeIf(region -> region.hides(row(), column()));
    }

    private static int commonPrefix(String[] old, String[] updated) {
        int prefix = 0;
        while (prefix < Math.min(old.length, updated.length) && old[prefix].equals(updated[prefix])) { prefix++; }
        return prefix;
    }

    private static int commonSuffix(String[] old, String[] updated, int prefix) {
        int suffix = 0;
        while (suffix < Math.min(old.length, updated.length) - prefix
                && old[old.length - 1 - suffix].equals(updated[updated.length - 1 - suffix])) { suffix++; }
        return suffix;
    }

    boolean readOnly() {
        return !Files.isWritable(file);
    }
    EditorSyntaxHighlighter highlighter() { return highlighter; }

    void breakpoints(Breakpoints value) { breakpoints = value; }

    void mutate(Runnable edit) {
        Revision before = revision();
        expansion.clear();
        edit.run();
        if (view != null) { syncView(); }
        if (!before.text().equals(text())) {
            textRevision++;
            version++;
            undo.push(before);
            while (undo.size() > HISTORY_LIMIT) { undo.removeLast(); }
            redo.clear();
            remapDiagnostics(before.text(), text());
            breakpoints.edited(before.text(), text());
            clearSelection();
            revealPending = true;
        }
    }

    /** Copies the caret line below itself and moves the caret to the copy, as one undoable step. */
    void duplicateLine() {
        mutate(() -> {
            int row = row();
            int column = column();
            rewrite(() -> {
                List<String> lines = new ArrayList<>(Arrays.asList(state.text().split("\n", -1)));
                lines.add(row + 1, lines.get(row));
                state.setText(String.join("\n", lines));
                place(state, row + 1, column);
                revealPending = true;
            });
        });
    }

    /** Replaces the whole text as one undoable step; the cursor keeps its place when the text still has it. */
    void replaceText(String replacement) {
        replaceText(replacement, row(), column());
    }

    /** Replaces the whole text as one undoable step, and puts the cursor at the given place of the new text. */
    void replaceText(String replacement, int caretRow, int caretColumn) {
        mutate(() -> rewrite(() -> load(replacement, caretRow, caretColumn)));
    }

    private void load(String text, int caretRow, int caretColumn) {
        expansion.clear();
        state.setText(text);
        place(state, caretRow, caretColumn);
        revealPending = true;
    }

    public boolean undo() { return restore(undo, redo); }
    public boolean redo() { return restore(redo, undo); }

    private boolean restore(Deque<Revision> from, Deque<Revision> to) {
        if (from.isEmpty()) { return false; }
        expansion.clear();
        to.push(revision());
        Revision revision = from.pop();
        rewrite(() -> {
            textRevision++;
            version++;
            load(revision.text(), revision.row(), revision.column());
        });
        diagnostics(revision.diagnostics());
        breakpoints.restore(revision.breakpoints());
        breakpoints.restoreBookmarks(revision.bookmarks());
        return true;
    }

    private Revision revision() {
        return new Revision(text(), row(), column(), diagnostics, breakpoints.snapshot(), breakpoints.bookmarkSnapshot());
    }

    void position(int row, int column) {
        expansion.clear();
        placeCaret(row, column);
    }

    private void placeCaret(int row, int column) {
        if (folded.values().removeIf(region -> region.hides(row, column))) {
            rebuildView();
        }
        place(state, row, column);
        if (view != null) {
            place(view, layout.toView(row()), layout.viewColumn(row(), column()));
            rememberViewCaret();
        }
        revealPending = true;
    }

    /** Moves the caret to a document row and column, clamped to the text, and drops a selection the move leaves behind. */
    void goTo(int row, int column) {
        int targetRow = Math.clamp(row, 0, state.lineCount() - 1);
        position(targetRow, Math.clamp(column, 0, state.getLine(targetRow).length()));
        dropPointerSelection();
    }

    /** Places the caret at a row and character column of the widget-facing view, as a pointer click does. */
    void placeView(int viewRow, int viewColumn) {
        expansion.clear();
        if (view == null) {
            place(state, viewRow, viewColumn);
            return;
        }
        place(view, viewRow, viewColumn);
        followViewCaret();
    }

    private void followViewCaret() {
        rememberViewCaret();
        int[] point = layout.documentPoint(placedViewRow, placedViewColumn);
        place(state, point[0], point[1]);
    }

    void pointerPress(int viewRow, int viewColumn) {
        placeView(viewRow, viewColumn);
        selection = SelectionCursor.collapsed(row(), column());
        pushSelection();
    }

    void pointerDrag(int viewRow, int viewColumn) {
        placeView(viewRow, viewColumn);
        SelectionCursor anchored = selection == null ? SelectionCursor.collapsed(row(), column()) : selection;
        selection = anchored.extendTo(row(), column());
        pushSelection();
    }

    /**
     * Runs a caret movement on the widget-facing state and extends the selection to the new caret,
     * keeping the anchor where the selection started. The move is not an edit: no undo step.
     */
    void extendSelection(Runnable move) {
        SelectionCursor anchored = selection == null ? SelectionCursor.collapsed(row(), column()) : selection;
        move.run();
        if (view != null) { syncView(); }
        selection = anchored.extendTo(row(), column());
        revealPending = true;
        pushSelection();
    }

    void extendSelectionByPage(boolean down, int rows) {
        extendSelection(() -> movePage(down, rows));
    }

    /**
     * Moves the caret by a page without extending a selection: the move ends the selection
     * like any caret key, needs no undo step, and the next paint scrolls the viewport to keep the caret visible.
     */
    void pageCaret(boolean down, int rows) {
        movePage(down, rows);
        if (view != null) { syncView(); }
        dropPointerSelection();
        revealPending = true;
    }

    private void movePage(boolean down, int rows) {
        for (int step = 0; step < rows; step++) {
            if (down) {
                state().moveCursorDown();
            } else {
                state().moveCursorUp();
            }
        }
    }

    void goToTextStart() {
        goTo(0, 0);
    }

    void goToTextEnd() {
        goTo(lineCount() - 1, Integer.MAX_VALUE);
    }

    /** Whether Extend Selection has to ask the language server for the enclosing ranges, which it does once per walk. */
    boolean expansionNeedsRanges() {
        return !expansion.live(selection());
    }

    /**
     * Selects the next range that encloses the selection. The walk takes its ranges from {@code enclosing} when they
     * are given, innermost first, and from the fallback ranges otherwise, and keeps them until the caret moves or the
     * text changes.
     *
     * @return false when no range encloses the selection any more
     */
    boolean expandSelection(List<SelectionCursor> enclosing) {
        SelectionCursor current = selection();
        if (!expansion.live(current)) {
            expansion.start(enclosing.isEmpty() ? fallbackRanges() : enclosing.stream().map(this::within).toList(),
                    current);
        }
        Optional<SelectionCursor> next = expansion.enclosing(current);
        if (next.isEmpty()) { return false; }
        expansion.push(current);
        selectRange(next.get());
        return true;
    }

    /** Restores the selection that the last Extend Selection step replaced. @return false when there is none */
    boolean shrinkSelection() {
        SelectionCursor current = selection();
        if (!expansion.live(current)) { return false; }
        Optional<SelectionCursor> previous = expansion.pop();
        previous.ifPresent(this::selectRange);
        return previous.isPresent();
    }

    private void selectRange(SelectionCursor range) {
        selection = range;
        placeCaret(range.cursorRow(), range.cursorCol());
        expansion.moved(range);
        pushSelection();
    }

    private List<SelectionCursor> fallbackRanges() {
        TextAreaState shown = state();
        List<SelectionCursor> ranges = SelectionFallback.around(Arrays.asList(shown.text().split("\n", -1)),
                highlighter::isCodeBracket, shown.cursorRow(), shown.cursorCol());
        return layout == null ? ranges : ranges.stream().map(layout::toDocument).toList();
    }

    /** Clamps a range from the language server to the text the document holds now. */
    private SelectionCursor within(SelectionCursor range) {
        int anchorRow = Math.clamp(range.anchorRow(), 0, state.lineCount() - 1);
        int cursorRow = Math.clamp(range.cursorRow(), 0, state.lineCount() - 1);
        return new SelectionCursor(anchorRow, Math.clamp(range.anchorCol(), 0, state.getLine(anchorRow).length()),
                cursorRow, Math.clamp(range.cursorCol(), 0, state.getLine(cursorRow).length()));
    }

    /** Selects the whole document: the anchor is the start of the text and the caret rests at its end. */
    void selectAll() {
        int last = state.lineCount() - 1;
        int lastColumn = state.getLine(last).length();
        selection = new SelectionCursor(0, 0, last, lastColumn);
        placeCaret(last, lastColumn);
        pushSelection();
    }

    SelectionCursor selection() {
        return selection == null ? SelectionCursor.collapsed(row(), column()) : selection;
    }

    String selectedText() {
        if (selection == null || selection.isEmpty()) { return ""; }
        StringBuilder text = new StringBuilder();
        for (int row = selection.startRow(); row <= selection.endRow(); row++) {
            String line = state.getLine(row);
            int from = row == selection.startRow() ? selection.startCol() : 0;
            int to = row == selection.endRow() ? selection.endCol() : line.length();
            if (row > selection.startRow()) { text.append('\n'); }
            text.append(line, Math.min(from, line.length()), Math.min(to, line.length()));
        }
        return text.toString();
    }

    boolean hasSelection() {
        return selection != null && !selection.isEmpty();
    }

    /** Replaces the selection, or inserts at the caret when nothing is selected, as one undoable step. */
    void replaceSelection(String replacement) {
        mutate(() -> splice(replacement));
    }

    /**
     * Replaces the ranges of {@code edit} and of the {@code additional} edits as one undoable step. The edits are
     * applied from the bottom of the text up, so each range still names the text it named before. The caret goes
     * {@code caretOffset} characters into the replacement of {@code edit}, shifted by the lines the additional
     * edits added above it. The ranges must not overlap; the caller checks that.
     */
    void replaceRanges(Replacement edit, List<Replacement> additional, int caretOffset) {
        mutate(() -> {
            Span main = spanOf(edit);
            List<Span> others = additional.stream().map(this::spanOf).toList();
            int shift = others.stream().filter(span -> span.end() <= main.start()).mapToInt(Span::delta).sum();
            int caret = main.start() + shift + caretOffset;
            List<Span> bottomUp = new ArrayList<>(others);
            bottomUp.add(main);
            bottomUp.sort(Comparator.comparingInt(Span::start).reversed());
            String updated = state.text();
            for (Span span : bottomUp) {
                updated = updated.substring(0, span.start()) + span.text() + updated.substring(span.end());
            }
            String result = updated;
            rewrite(() -> loadAt(result, caret));
        });
    }

    private Span spanOf(Replacement change) {
        return new Span(offsetOf(change.startLine(), change.startColumn()),
                offsetOf(change.endLine(), change.endColumn()), change.newText());
    }

    /** A range of the text as offsets into the text it was measured in, with the text that replaces it. */
    private record Span(int start, int end, String text) {

        int delta() {
            return text.length() - (end - start);
        }
    }

    /**
     * Removes the selected text inside an edit that is already a single undo step, so a typed
     * character or Backspace applies to the selection instead of the characters around the caret.
     */
    void deleteSelectionWithinEdit() {
        if (hasSelection()) { splice(""); }
    }

    private void splice(String replacement) {
        SelectionCursor range = hasSelection() ? selection : SelectionCursor.collapsed(row(), column());
        int start = offsetOf(range.startRow(), range.startCol());
        int end = offsetOf(range.endRow(), range.endCol());
        String text = state.text();
        String updated = text.substring(0, start) + replacement + text.substring(end);
        rewrite(() -> loadAt(updated, start + replacement.length()));
    }

    private void loadAt(String text, int caret) {
        int caretRow = (int) text.substring(0, caret).chars().filter(c -> c == '\n').count();
        load(text, caretRow, caret - (text.lastIndexOf('\n', caret - 1) + 1));
    }

    private int offsetOf(int row, int column) {
        int offset = 0;
        for (int line = 0; line < row; line++) { offset += state.getLine(line).length() + 1; }
        return offset + Math.min(column, state.getLine(row).length());
    }

    void clearSelection() {
        selection = null;
        pushSelection();
    }

    /** Ends a pointer selection once the caret left it; a selection set on the highlighter alone stays. */
    void dropPointerSelection() {
        if (selection != null) { clearSelection(); }
    }

    private void pushSelection() {
        SelectionCursor shown = selection == null ? SelectionCursor.collapsed(0, 0)
                : layout == null ? selection : layout.toView(selection);
        highlighter.setSelection(shown);
    }

    void scrollBy(int rows, int visibleRows) {
        if (rows < 0) {
            state().scrollUp(-rows);
        } else {
            state().scrollDown(rows, visibleRows);
        }
    }

    int scrollRow() { return state().scrollRow(); }
    int scrollCol() { return state().scrollCol(); }

    String documentLine(int documentRow) {
        return documentRow >= 0 && documentRow < state.lineCount() ? state.getLine(documentRow) : "";
    }

    void requestReveal() { revealPending = true; }

    boolean consumeReveal() {
        boolean pending = revealPending;
        revealPending = false;
        return pending;
    }

    /**
     * Runs the widget paint with the caret parked inside the viewport when the caret sits outside it,
     * so the widget's own follow-the-caret step cannot scroll a viewport that was moved away from the
     * caret. The caret is restored afterwards; nothing else about the document changes.
     */
    void paintViewport(int visibleRows, Runnable paint) {
        TextAreaState target = state();
        int row = target.cursorRow();
        int top = target.scrollRow();
        if (row >= top && row < top + visibleRows) {
            paint.run();
            return;
        }
        int column = target.cursorCol();
        int parkRow = top;
        for (int candidate = top; candidate < Math.min(top + visibleRows, target.lineCount()); candidate++) {
            if (target.getLine(candidate).length() >= target.scrollCol()) {
                parkRow = candidate;
                break;
            }
        }
        place(target, parkRow, target.scrollCol());
        try {
            paint.run();
        } finally {
            place(target, row, column);
        }
    }

    private static void place(TextAreaState target, int row, int column) {
        target.moveCursorToStart();
        for (int i = 0; i < Math.clamp(row, 0, target.lineCount() - 1); i++) { target.moveCursorDown(); }
        while (target.cursorCol() < column) {
            int previous = target.cursorCol();
            target.moveCursorRight();
            if (target.cursorCol() <= previous) { target.moveCursorLeft(); break; }
        }
    }

    /**
     * Writes the widget's edits of the folded view back into the full text. An edit that touches a folded row is
     * discarded and unfolds its region.
     */
    private void syncView() {
        String[] shown = view.text().split("\n", -1);
        if (!Arrays.equals(shown, viewLines)) {
            int prefix = commonPrefix(viewLines, shown);
            int suffix = commonSuffix(viewLines, shown, prefix);
            int oldEnd = viewLines.length - suffix;
            List<FoldRegion> touched = IntStream.range(prefix, oldEnd).mapToObj(layout::at)
                    .filter(region -> region != null).toList();
            if (!touched.isEmpty()) {
                touched.forEach(region -> folded.remove(region.start()));
                rebuildView();
                return;
            }
            List<String> full = new ArrayList<>(Arrays.asList(state.text().split("\n", -1)));
            int from = prefix == viewLines.length ? full.size() : layout.toDocument(prefix);
            int to = oldEnd == viewLines.length ? full.size() : layout.toDocument(oldEnd);
            List<String> replacement = Arrays.asList(shown).subList(prefix, shown.length - suffix);
            int delta = replacement.size() - (to - from);
            full.subList(from, to).clear();
            full.addAll(from, replacement);
            List<FoldRegion> moved = new ArrayList<>(folded.values());
            folded.clear();
            moved.forEach(region -> {
                FoldRegion at = region.start() >= to ? region.shifted(delta) : region;
                folded.put(at.start(), at);
            });
            state.setText(String.join("\n", full));
            textRevision++;
            version++;
            layout = new FoldLayout(folded.values());
            viewLines = shown;
            followViewCaret();
            return;
        }
        if (view.cursorRow() != placedViewRow || view.cursorCol() != placedViewColumn) {
            followViewCaret();
        }
    }

    boolean find(String query) {
        if (query == null || query.isEmpty()) { return false; }
        String content = text();
        int offset = 0;
        for (int row = 0; row < row(); row++) { offset += state.getLine(row).length() + 1; }
        int match = content.indexOf(query, Math.min(content.length(), offset + column() + 1));
        if (match < 0) { match = content.indexOf(query); }
        if (match < 0) { return false; }
        String prefix = content.substring(0, match);
        int row = (int) prefix.chars().filter(c -> c == '\n').count();
        int lastBreak = prefix.lastIndexOf('\n');
        position(row, match - lastBreak - 1);
        return true;
    }

    void save() throws IOException {
        String diskText = text().replace("\n", newline);
        boolean exists = Files.exists(file, LinkOption.NOFOLLOW_LINKS);
        if (savedDiskText == null) {
            if (exists) { throw externalChange(); }
            // CREATE_NEW ensures a file that reappears after the check is never truncated.
            try (var output = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) {
                output.write(diskText.getBytes(StandardCharsets.UTF_8));
            }
        } else {
            if (!exists || !readExisting().equals(savedDiskText)) {
                throw externalChange();
            }
            try (var output = Files.newOutputStream(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                    LinkOption.NOFOLLOW_LINKS)) {
                output.write(diskText.getBytes(StandardCharsets.UTF_8));
            }
        }
        savedDiskText = diskText;
        savedText = text();
        textRevision++;
    }

    /** Puts recovered unsaved text into a restored document without making it an undo step. */
    void recoverText(String recovered) {
        folded.clear();
        rebuildView();
        state.setText(recovered);
        textRevision++;
        version++;
    }

    private static IOException externalChange() {
        return new IOException("File changed outside the editor; reload or save your changes elsewhere");
    }

    private String readExisting() throws IOException {
        try (var channel = Files.newByteChannel(file, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
                var input = Channels.newInputStream(channel)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    void reported(List<Diagnostic> values) {
        analysed = true;
        diagnostics(values);
    }

    void unreported() {
        analysed = false;
        diagnostics(List.of());
    }

    void diagnostics(List<Diagnostic> values) {
        diagnostics = List.copyOf(values);
        paintDiagnostics();
    }

    private void paintDiagnostics() {
        highlighter.setDiagnostics(diagnostics.stream().map(value -> new EditorSyntaxHighlighter.Diagnostic(
                shownRow(value.startLine()), switch (value.severity()) {
                    case ERROR -> EditorSyntaxHighlighter.Severity.ERROR;
                    case WARNING -> EditorSyntaxHighlighter.Severity.WARNING;
                    default -> EditorSyntaxHighlighter.Severity.INFO;
                })).toList());
        highlighter.setDeprecated(diagnostics.stream().filter(Diagnostic::deprecated)
                .flatMap(this::deprecatedRanges).toList());
    }

    private Stream<EditorSyntaxHighlighter.DeprecatedRange> deprecatedRanges(Diagnostic value) {
        return IntStream.rangeClosed(value.startLine(), value.endLine())
                .filter(row -> viewRow(row) >= 0)
                .mapToObj(row -> new EditorSyntaxHighlighter.DeprecatedRange(
                        viewRow(row),
                        row == value.startLine() ? value.startColumn() : 0,
                        row == value.endLine() ? value.endColumn() : Integer.MAX_VALUE));
    }

    private void remapDiagnostics(String before, String after) {
        String[] oldLines = before.split("\n", -1);
        String[] newLines = after.split("\n", -1);
        int prefix = 0;
        while (prefix < Math.min(oldLines.length, newLines.length)
                && oldLines[prefix].equals(newLines[prefix])) { prefix++; }
        int delta = newLines.length - oldLines.length;
        if (delta == 0) { return; }
        List<Diagnostic> mapped = new ArrayList<>();
        for (Diagnostic diagnostic : diagnostics) {
            int start = diagnostic.startLine() >= prefix ? Math.max(prefix, diagnostic.startLine() + delta) : diagnostic.startLine();
            int end = diagnostic.endLine() >= prefix ? Math.max(start, diagnostic.endLine() + delta) : diagnostic.endLine();
            mapped.add(new Diagnostic(diagnostic.filePath(), start, diagnostic.startColumn(), end,
                    diagnostic.endColumn(), diagnostic.severity(), diagnostic.source(), diagnostic.message(),
                    diagnostic.deprecated()));
        }
        diagnostics(mapped);
    }
}
