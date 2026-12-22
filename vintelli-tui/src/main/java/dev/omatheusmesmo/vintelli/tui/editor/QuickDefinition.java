package dev.omatheusmesmo.vintelli.tui.editor;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.tui.OverlayKey;
import dev.omatheusmesmo.vintelli.tui.OverlayRegion;

/**
 * State and rules of the Quick Definition popup: the declarations found for the symbol, the one shown and the first
 * row of its source in view. Up, Down and the page keys scroll, Alt+Left and Alt+Right page between declarations,
 * Enter asks to open the one shown and Escape closes. It holds no TamboUI type: {@link QuickDefinitionOverlay} draws
 * it and reports the rows it has room for.
 */
public final class QuickDefinition {

    private static final int WHEEL_STEP = 3;

    /**
     * One declaration.
     *
     * @param file the file of the declaration
     * @param externalUri the server URI of a source that is not a file, empty for a file
     * @param line zero based line of the declaration
     * @param header what the popup titles the declaration with, such as {@code Util.java:42}
     * @param lines the source lines of the declaration, at least one
     */
    public record Target(Path file, String externalUri, int line, String header, List<String> lines) {
        public Target {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(externalUri, "externalUri");
            Objects.requireNonNull(header, "header");
            lines = List.copyOf(lines);
        }
    }

    /** What the overlay draws: the declaration, its position among the declarations and the first row in view. */
    public record View(Target target, int index, int count, int firstRow) {
    }

    private List<Target> targets = List.of();
    private int index;
    private int firstRow;
    private int visibleRows;
    private OverlayRegion panel = OverlayRegion.EMPTY;

    public synchronized void open(List<Target> found) {
        targets = List.copyOf(found);
        index = 0;
        firstRow = 0;
        panel = OverlayRegion.EMPTY;
    }

    public synchronized void close() {
        targets = List.of();
    }

    public synchronized boolean isOpen() {
        return !targets.isEmpty();
    }

    public synchronized Optional<View> view() {
        return isOpen() ? Optional.of(new View(targets.get(index), index, targets.size(), firstRow))
                : Optional.empty();
    }

    /**
     * @param alt whether Alt was held, which turns Left and Right into paging between declarations
     * @return the declaration Enter asks to open; the popup stays open until the caller closes it
     */
    public synchronized Optional<Target> press(OverlayKey key, boolean alt) {
        if (!isOpen()) {
            return Optional.empty();
        }
        switch (key) {
            case ESCAPE -> close();
            case ENTER -> {
                return Optional.of(targets.get(index));
            }
            case UP -> scroll(-1);
            case DOWN -> scroll(1);
            case PAGE_UP -> scroll(-Math.max(1, visibleRows));
            case PAGE_DOWN -> scroll(Math.max(1, visibleRows));
            case LEFT -> turn(alt ? -1 : 0);
            case RIGHT -> turn(alt ? 1 : 0);
            default -> {
            }
        }
        return Optional.empty();
    }

    /** @param direction negative for a wheel up, positive for a wheel down, zero for nothing */
    public synchronized void wheel(int direction) {
        if (isOpen()) {
            scroll(Integer.signum(direction) * WHEEL_STEP);
        }
    }

    /** @return whether the cell is on the panel as it was last drawn */
    public synchronized boolean covers(int x, int y) {
        return isOpen() && panel.contains(x, y);
    }

    synchronized void layout(OverlayRegion drawn, int rows) {
        panel = drawn;
        visibleRows = Math.max(0, rows);
        if (isOpen()) {
            scroll(0);
        }
    }

    private void scroll(int rows) {
        int last = Math.max(0, targets.get(index).lines().size() - Math.max(1, visibleRows));
        firstRow = Math.clamp(firstRow + rows, 0, last);
    }

    private void turn(int direction) {
        if (direction != 0) {
            index = Math.floorMod(index + direction, targets.size());
            firstRow = 0;
        }
    }
}
