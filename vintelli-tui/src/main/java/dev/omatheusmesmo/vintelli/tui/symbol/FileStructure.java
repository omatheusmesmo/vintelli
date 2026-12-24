package dev.omatheusmesmo.vintelli.tui.symbol;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.api.search.FuzzyMatcher;
import dev.omatheusmesmo.vintelli.tui.OverlayKey;
import dev.omatheusmesmo.vintelli.tui.OverlayRegion;

/**
 * State and rules of the File Structure popup: the outline of one file, the typed filter and the selected row. A
 * filter keeps the symbols that match it and the symbols that enclose them, in document order, and selects the best
 * match. Without a filter the innermost symbol around the caret is selected. It holds no TamboUI type:
 * {@link FileStructureOverlay} draws it and reports where the rows are.
 */
public final class FileStructure {

    private static final int PAGE = 10;

    /** A confirmed symbol: the file and the zero-based line of its name. */
    public record Target(Path file, int line) {
    }

    /** One symbol with its nesting level. */
    public record Row(DocumentSymbol symbol, int depth) {
    }

    /** What the overlay draws; {@code error} is null unless the outline could not be read. */
    public record View(String query, int selected, List<Row> rows, boolean loading, String error) {
    }

    private Path file;
    private int caretLine;
    private long request;
    private String query = "";
    private int selected;
    private int first;
    private int visibleRows;
    private List<DocumentSymbol> symbols = List.of();
    private List<Row> rows = List.of();
    private boolean loading;
    private String error;
    private OverlayRegion panel = OverlayRegion.EMPTY;
    private OverlayRegion inner = OverlayRegion.EMPTY;

    /** @return the number of the request that {@link #publish} has to answer */
    public synchronized long open(Path opened, int caret) {
        file = opened;
        caretLine = caret;
        query = "";
        selected = 0;
        first = 0;
        symbols = List.of();
        rows = List.of();
        error = null;
        loading = true;
        panel = OverlayRegion.EMPTY;
        inner = OverlayRegion.EMPTY;
        return ++request;
    }

    /** Takes the answer of a request; an answer of a closed or superseded popup is dropped. */
    public synchronized void publish(long answered, CapabilityResult<List<DocumentSymbol>> result) {
        if (!isOpen() || answered != request) {
            return;
        }
        loading = false;
        if (result instanceof CapabilityResult.Ok<List<DocumentSymbol>> ok) {
            symbols = List.copyOf(ok.value());
            refresh();
        } else {
            error = describe(result.failureOf().orElseThrow());
        }
    }

    public synchronized void close() {
        file = null;
        loading = false;
    }

    public synchronized boolean isOpen() {
        return file != null;
    }

    public synchronized View view() {
        return new View(query, selected, rows, loading, error);
    }

    /** @return the symbol Enter confirmed, which closes the popup */
    public synchronized Optional<Target> press(OverlayKey key, int codePoint) {
        if (!isOpen()) {
            return Optional.empty();
        }
        switch (key) {
            case ESCAPE -> close();
            case ENTER -> {
                return confirm(selected);
            }
            case UP -> move(-1);
            case DOWN -> move(1);
            case PAGE_UP -> move(-Math.max(1, visibleRows == 0 ? PAGE : visibleRows));
            case PAGE_DOWN -> move(Math.max(1, visibleRows == 0 ? PAGE : visibleRows));
            case BACKSPACE -> backspace();
            case TEXT -> type(codePoint);
            default -> {
            }
        }
        return Optional.empty();
    }

    /** @return the symbol of the clicked row; a click outside the panel closes the popup */
    public synchronized Optional<Target> click(int x, int y) {
        if (!isOpen()) {
            return Optional.empty();
        }
        if (!panel.contains(x, y)) {
            close();
            return Optional.empty();
        }
        int row = y - inner.y() - 1;
        if (!inner.contains(x, y) || row < 0 || row >= visibleRows) {
            return Optional.empty();
        }
        return confirm(first + row);
    }

    /** @param direction negative for a wheel up, positive for a wheel down, zero for nothing */
    public synchronized void wheel(int direction) {
        if (isOpen()) {
            move(Integer.signum(direction));
        }
    }

    /** Records where the panel was drawn and returns the first row of the list in view. */
    synchronized int layout(OverlayRegion drawn, OverlayRegion content, int shownRows) {
        panel = drawn;
        inner = content;
        visibleRows = Math.max(0, shownRows);
        first = Math.clamp(first, Math.max(0, selected - visibleRows + 1), selected);
        return first;
    }

    private Optional<Target> confirm(int index) {
        if (index < 0 || index >= rows.size()) {
            return Optional.empty();
        }
        Target target = new Target(file, rows.get(index).symbol().selectionStartLine());
        close();
        return Optional.of(target);
    }

    private void move(int delta) {
        selected = Math.clamp(selected + delta, 0, Math.max(0, rows.size() - 1));
    }

    private void type(int codePoint) {
        if (Character.isValidCodePoint(codePoint) && !Character.isISOControl(codePoint)) {
            query += Character.toString(codePoint);
            refresh();
        }
    }

    private void backspace() {
        if (!query.isEmpty()) {
            query = query.substring(0, query.length() - Character.charCount(query.codePointBefore(query.length())));
            refresh();
        }
    }

    private void refresh() {
        List<Row> kept = new ArrayList<>();
        for (DocumentSymbol symbol : symbols) {
            collect(symbol, 0, kept);
        }
        rows = List.copyOf(kept);
        selected = query.isEmpty() ? enclosingRow() : bestRow();
    }

    private boolean collect(DocumentSymbol symbol, int depth, List<Row> into) {
        int position = into.size();
        boolean matched = FuzzyMatcher.score(symbol.name(), query) >= 0;
        boolean encloses = false;
        for (DocumentSymbol child : symbol.children()) {
            encloses |= collect(child, depth + 1, into);
        }
        if (matched || encloses) {
            into.add(position, new Row(symbol, depth));
        }
        return matched || encloses;
    }

    private int enclosingRow() {
        int found = 0;
        for (int index = 0; index < rows.size(); index++) {
            DocumentSymbol symbol = rows.get(index).symbol();
            if (symbol.startLine() <= caretLine && caretLine <= symbol.endLine()) {
                found = index;
            }
        }
        return found;
    }

    private int bestRow() {
        int found = 0;
        int best = -1;
        for (int index = 0; index < rows.size(); index++) {
            int score = FuzzyMatcher.score(rows.get(index).symbol().name(), query);
            if (score > best) {
                best = score;
                found = index;
            }
        }
        return found;
    }

    private static String describe(CapabilityFailure failure) {
        return failure.detail().isBlank() ? failure.reason() : failure.reason() + ": " + failure.detail();
    }
}
