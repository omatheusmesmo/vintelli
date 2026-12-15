package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.OverlayKey;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * State and rules of the keymap help overlay: whether it is open, the type-to-filter
 * text, which key closes it and how many actions fit the panel. Bound actions come
 * before unbound ones and keep their catalog order inside each group. It holds no
 * TamboUI type.
 */
final class KeymapHelpController {

    private final List<KeyAction> actions;
    private String filter = "";
    private boolean open;

    KeymapHelpController(List<KeyAction> actions, Predicate<KeyAction> bound) {
        this.actions = boundFirst(actions, bound);
    }

    private static List<KeyAction> boundFirst(List<KeyAction> actions, Predicate<KeyAction> bound) {
        List<KeyAction> ordered = new ArrayList<>(actions.size());
        actions.stream().filter(bound).forEach(ordered::add);
        actions.stream().filter(bound.negate()).forEach(ordered::add);
        return List.copyOf(ordered);
    }

    void open() {
        filter = "";
        open = true;
    }

    void close() {
        open = false;
    }

    boolean isOpen() {
        return open;
    }

    /**
     * Escape and the keymap help chord close the overlay; typed text filters the rows
     * by label or action id, Backspace erases the last character, and every other key
     * is swallowed.
     */
    void press(OverlayKey key, int codePoint, boolean keymapHelpChord) {
        if (key == OverlayKey.ESCAPE || keymapHelpChord) {
            close();
        } else if (key == OverlayKey.TEXT) {
            filter += Character.toString(codePoint);
        } else if (key == OverlayKey.BACKSPACE && !filter.isEmpty()) {
            filter = filter.substring(0, filter.offsetByCodePoints(filter.length(), -1));
        }
    }

    String filter() {
        return filter;
    }

    /** Every action of the catalog, bound ones first. */
    List<KeyAction> actions() {
        return actions;
    }

    List<KeyAction> visibleActions() {
        String query = filter.toLowerCase(Locale.ROOT);
        return actions.stream()
                .filter(action -> action.label().toLowerCase(Locale.ROOT).contains(query)
                        || action.id().toLowerCase(Locale.ROOT).contains(query))
                .toList();
    }

    int totalCount() {
        return actions.size();
    }

    int matchCount() {
        return visibleActions().size();
    }

    int panelHeight() {
        return Math.max(6, matchCount() + 4);
    }

    int shownActions(int visibleRows) {
        return Math.min(matchCount(), Math.max(0, visibleRows));
    }

    int hiddenActions(int visibleRows) {
        return matchCount() - shownActions(visibleRows);
    }
}
