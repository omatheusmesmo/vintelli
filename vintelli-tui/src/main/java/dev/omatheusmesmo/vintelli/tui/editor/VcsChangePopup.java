package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.tui.Keys;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The popup of one change, opened from the change bar: the {@code HEAD} lines the change replaces and the actions on it.
 * It is drawn over the top right of the text area, and its keys are {@code r} (rollback), {@code p} and {@code n}
 * (previous and next change), {@code c} (copy the old text) and Escape (close).
 */
final class VcsChangePopup {

    static final int MAX_WIDTH = 72;
    static final int MAX_OLD_LINES = 8;
    private static final int MIN_WIDTH = 20;
    private static final String SEPARATOR = "  ";

    enum Action {
        ROLLBACK("Rollback (r)"), PREVIOUS("Previous (p)"), NEXT("Next (n)"), COPY("Copy (c)"), CLOSE("Close (Esc)");

        private final String label;

        Action(String label) {
            this.label = label;
        }
    }

    /** The change the popup shows: its file, its hunk and its place among the changes of the file. */
    record Model(String file, LineHunks.Hunk hunk, int index, int total) {
    }

    private VcsChangePopup() {
    }

    static Optional<Action> actionOf(KeyEvent key) {
        if (Keys.is(key, KeyCode.ESCAPE)) {
            return Optional.of(Action.CLOSE);
        }
        if (key.isCharIgnoreCase('r')) {
            return Optional.of(Action.ROLLBACK);
        }
        if (key.isCharIgnoreCase('p')) {
            return Optional.of(Action.PREVIOUS);
        }
        if (key.isCharIgnoreCase('n')) {
            return Optional.of(Action.NEXT);
        }
        if (key.isCharIgnoreCase('c')) {
            return Optional.of(Action.COPY);
        }
        return Optional.empty();
    }

    /** @return the rectangle the popup takes in {@code area}, empty when the area is too narrow to show it */
    static Rect rect(Rect area, Model model) {
        int width = Math.min(MAX_WIDTH, area.width() - 2);
        if (width < MIN_WIDTH || area.height() < 3) {
            return Rect.ZERO;
        }
        int shownLines = Math.min(model.hunk().oldLines().size(), MAX_OLD_LINES);
        boolean more = model.hunk().oldLines().size() > MAX_OLD_LINES;
        int height = Math.min(area.height(), 1 + shownLines + (more ? 1 : 0) + 1);
        return new Rect(area.right() - width - 1, area.y() + 1, width, height);
    }

    /** @return the action whose label covers the cell {@code (x, y)} of the popup, empty for any other cell */
    static Optional<Action> actionAt(Rect popup, int x, int y) {
        if (y != popup.bottom() - 1) {
            return Optional.empty();
        }
        int column = x - (popup.x() + 1);
        if (column < 0 || column >= actionRowWidth(popup)) {
            return Optional.empty();
        }
        int offset = 0;
        for (Action action : Action.values()) {
            int end = offset + action.label.length();
            if (column >= offset && column < end) {
                return Optional.of(action);
            }
            offset = end + SEPARATOR.length();
        }
        return Optional.empty();
    }

    private static int actionRowWidth(Rect popup) {
        return popup.width() - 2;
    }

    static void paint(Buffer buffer, Rect popup, Model model, RenderContext context) {
        if (popup.isEmpty()) {
            return;
        }
        Style background = EditorElement.roleStyle(context, "editor-diff-text");
        Style title = EditorElement.roleStyle(context, "editor-diff-title");
        Style removed = EditorElement.roleStyle(context, "vcs-deleted");
        Style action = EditorElement.roleStyle(context, "editor-diff-context");
        for (int y = popup.y(); y < popup.bottom(); y++) {
            buffer.setString(popup.x(), y, " ".repeat(popup.width()), background);
        }
        buffer.setString(popup.x() + 1, popup.y(), clip(header(model), popup.width() - 2), title);
        List<String> old = model.hunk().oldLines();
        for (int index = 0; index < Math.min(old.size(), MAX_OLD_LINES); index++) {
            int y = popup.y() + 1 + index;
            if (y < popup.bottom() - 1) {
                buffer.setString(popup.x() + 1, y, clip("- " + old.get(index), popup.width() - 2), removed);
            }
        }
        if (old.size() > MAX_OLD_LINES && popup.bottom() - 2 > popup.y()) {
            buffer.setString(popup.x() + 1, popup.bottom() - 2,
                    "... " + (old.size() - MAX_OLD_LINES) + " more lines", removed);
        }
        buffer.setString(popup.x() + 1, popup.bottom() - 1, clip(actionRow(), actionRowWidth(popup)), action);
    }

    private static String actionRow() {
        return String.join(SEPARATOR, Arrays.stream(Action.values()).map(entry -> entry.label).toList());
    }

    private static String header(Model model) {
        String kind = switch (model.hunk().kind()) {
            case ADDED -> "Added";
            case MODIFIED -> "Modified";
            case DELETED -> "Deleted";
        };
        return "Change " + (model.index() + 1) + " of " + model.total() + ": " + kind + " line"
                + (model.hunk().rowCount() == 1 ? "" : "s") + " at " + (model.hunk().firstRow() + 1);
    }

    private static String clip(String text, int width) {
        return text.length() <= width ? text : text.substring(0, Math.max(0, width));
    }
}
