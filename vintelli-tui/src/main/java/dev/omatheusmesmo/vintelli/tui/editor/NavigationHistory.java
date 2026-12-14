package dev.omatheusmesmo.vintelli.tui.editor;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

/**
 * The caret places Back and Forward walk, as IntelliJ keeps them, and the places Recent Locations and Last Edit
 * Location read. A jump records the place it left when it changes file or moves the caret more than
 * {@value #SMALL_MOVE_LINES} lines, and drops the forward places, so a new jump after going back starts a new branch.
 * Each direction keeps at most {@value #CAPACITY} places, the oldest leaving first, and a place equal to the one on top
 * of its stack (same file and line) is not stacked twice. The recent list keeps the newest {@value #RECENT_CAPACITY}
 * places, where an edit marks its place as changed and a visit is the arrival of a far jump.
 */
final class NavigationHistory {

    /** A caret place: the file and the zero based line and column. */
    record Place(Path file, int line, int column) {

        boolean sameLine(Place other) {
            return other != null && file.equals(other.file) && line == other.line;
        }
    }

    /** A recent place, marked as changed when an edit was made on its line. */
    record Visit(Place place, boolean changed) {
    }

    static final int CAPACITY = 25;
    static final int RECENT_CAPACITY = 50;
    static final int SMALL_MOVE_LINES = 5;

    private final Deque<Place> back = new ArrayDeque<>();
    private final Deque<Place> forward = new ArrayDeque<>();
    private final Deque<Visit> recent = new ArrayDeque<>();

    /**
     * Records {@code from} as the place a jump to {@code to} left, unless the jump stayed close to it, and records
     * {@code to} as a visit when the jump is far.
     */
    void jumped(Place from, Place to) {
        if (to == null || from != null && !farApart(from, to)) {
            return;
        }
        if (from != null) {
            forward.clear();
            push(back, from);
        }
        remember(to, false);
    }

    /** Records the caret place of an edit, which Last Edit Location jumps to. */
    void edited(Place place) {
        if (place != null) {
            remember(place, true);
        }
    }

    /** The recent places, the newest first. */
    List<Visit> recent() {
        return List.copyOf(recent);
    }

    /**
     * The newest changed place that is still available when the caret is not on an edit; when it is on one, the next
     * older available edit. Repeated calls therefore walk the edits from the newest to the oldest.
     */
    Optional<Place> lastEdit(Place current, Predicate<Path> available) {
        List<Place> edits = recent.stream()
                .filter(Visit::changed)
                .map(Visit::place)
                .filter(place -> available.test(place.file()))
                .toList();
        int onEdit = -1;
        for (int index = 0; index < edits.size() && onEdit < 0; index++) {
            if (edits.get(index).sameLine(current)) {
                onEdit = index;
            }
        }
        int next = onEdit + 1;
        return next < edits.size() ? Optional.of(edits.get(next)) : Optional.empty();
    }

    /**
     * Pops the newest back place whose file is still available, stacking {@code current} as a forward place. Places of
     * unavailable files are dropped on the way.
     */
    Optional<Place> back(Place current, Predicate<Path> available) {
        return walk(back, forward, current, available);
    }

    /** Pops the newest forward place whose file is still available, stacking {@code current} as a back place. */
    Optional<Place> forward(Place current, Predicate<Path> available) {
        return walk(forward, back, current, available);
    }

    /** Moves the lines of the places in {@code file} after an edit of that file. */
    void shift(Path file, IntUnaryOperator lines) {
        shift(back, file, lines);
        shift(forward, file, lines);
        List<Visit> shifted = recent.stream()
                .map(visit -> visit.place().file().equals(file)
                        ? new Visit(moved(visit.place(), lines), visit.changed()) : visit)
                .toList();
        recent.clear();
        recent.addAll(shifted);
    }

    private void remember(Place place, boolean changed) {
        boolean alreadyChanged = recent.stream().anyMatch(visit -> visit.changed() && visit.place().sameLine(place));
        recent.removeIf(visit -> visit.place().sameLine(place));
        recent.addFirst(new Visit(place, changed || alreadyChanged));
        while (recent.size() > RECENT_CAPACITY) {
            recent.removeLast();
        }
    }

    private static Optional<Place> walk(Deque<Place> from, Deque<Place> to, Place current, Predicate<Path> available) {
        while (!from.isEmpty()) {
            Place target = from.pop();
            if (!available.test(target.file()) || target.sameLine(current)) {
                continue;
            }
            if (current != null) {
                push(to, current);
            }
            return Optional.of(target);
        }
        return Optional.empty();
    }

    private static boolean farApart(Place from, Place to) {
        return !from.file().equals(to.file()) || Math.abs(from.line() - to.line()) > SMALL_MOVE_LINES;
    }

    private static void push(Deque<Place> stack, Place place) {
        if (place.sameLine(stack.peekFirst())) {
            return;
        }
        stack.addFirst(place);
        while (stack.size() > CAPACITY) {
            stack.removeLast();
        }
    }

    private static void shift(Deque<Place> stack, Path file, IntUnaryOperator lines) {
        List<Place> shifted = stack.stream()
                .map(place -> place.file().equals(file) ? moved(place, lines) : place)
                .toList();
        stack.clear();
        stack.addAll(shifted);
    }

    private static Place moved(Place place, IntUnaryOperator lines) {
        return new Place(place.file(), lines.applyAsInt(place.line()), place.column());
    }
}
