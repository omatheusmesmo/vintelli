package dev.omatheusmesmo.vintelli.tui.editor;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * The changes of the open files against their {@code HEAD} text, measured on the unsaved buffer. The version control
 * refresh publishes the {@code HEAD} text of each open file; a file without an entry has no changes shown. A text edit
 * is recomputed after the debounce time on a virtual thread, and a result is dropped when the text or the heads moved on
 * meanwhile. The shown hunks are read on the render thread and may trail the typing by the debounce time.
 */
public final class VcsChanges {

    static final Duration DEBOUNCE = Duration.ofMillis(250);

    private final Duration debounce;
    private final AtomicLong ticket = new AtomicLong();
    private volatile Consumer<Runnable> redraw;
    private volatile Map<String, Optional<String>> heads = Map.of();
    private final Map<String, List<LineHunks.Hunk>> shown = new HashMap<>();
    private String observedFile;
    private String observedText;
    private List<LineHunks.Hunk> markedSource = List.of();
    private int markedLast = -1;
    private Set<Integer> marked = Set.of();

    /**
     * @param redraw hands a result to the render thread, which applies it and asks for a frame; until
     *               {@link #attachRedraw} is called, a result is applied on the thread that computed it
     */
    public VcsChanges(Consumer<Runnable> redraw) {
        this(redraw, DEBOUNCE);
    }

    VcsChanges(Consumer<Runnable> redraw, Duration debounce) {
        this.redraw = redraw;
        this.debounce = debounce;
    }

    public void attachRedraw(Consumer<Runnable> deliver) {
        redraw = deliver;
    }

    /**
     * @param published the {@code HEAD} text of each open file keyed by its project relative path; an empty value is a
     *                  file that is new in the index, so every line of it is added
     */
    synchronized void publishHeads(Map<String, Optional<String>> published) {
        heads = Map.copyOf(published);
        ticket.incrementAndGet();
        observedFile = null;
        observedText = null;
        shown.clear();
    }

    /** Recomputes the shown hunks of one file now, for the text the caller holds. */
    synchronized void recompute(String file, String text) {
        ticket.incrementAndGet();
        observedFile = file;
        observedText = text;
        shown.put(file, hunksOf(file, text));
    }

    /** The rows that carry a change mark, cached until the shown hunks or the last row change. */
    synchronized Set<Integer> markedRows(String file, int lastRow) {
        List<LineHunks.Hunk> hunks = shown(file);
        if (hunks != markedSource || lastRow != markedLast) {
            marked = LineHunks.markedRows(hunks, lastRow);
            markedSource = hunks;
            markedLast = lastRow;
        }
        return marked;
    }

    /** Reports the file the editor draws; a file or a text that changed starts the debounce. */
    synchronized void observe(String file, String text) {
        if (file.equals(observedFile) && text.equals(observedText)) {
            return;
        }
        observedFile = file;
        observedText = text;
        long issued = ticket.incrementAndGet();
        if (!heads.containsKey(file)) {
            shown.remove(file);
            return;
        }
        schedule(issued, file, text);
    }

    List<LineHunks.Hunk> hunksOf(String file, String text) {
        Map<String, Optional<String>> published = heads;
        if (!published.containsKey(file)) {
            return List.of();
        }
        List<String> base = published.get(file).map(LineHunks::lines).orElse(List.of());
        return LineHunks.between(base, LineHunks.lines(text));
    }

    synchronized List<LineHunks.Hunk> shown(String file) {
        return shown.getOrDefault(file, List.of());
    }

    private void schedule(long issued, String file, String text) {
        Thread.ofVirtual().name("vintelli-vcs-changes").start(() -> {
            try {
                Thread.sleep(debounce);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (ticket.get() != issued) {
                return;
            }
            List<LineHunks.Hunk> result = hunksOf(file, text);
            redraw.accept(() -> publish(issued, file, result));
        });
    }

    private synchronized void publish(long issued, String file, List<LineHunks.Hunk> result) {
        if (ticket.get() == issued) {
            shown.put(file, result);
        }
    }

    static String glyph(LineHunks.Kind kind, boolean ascii) {
        return switch (kind) {
            case ADDED -> ascii ? "+" : "▎";
            case MODIFIED -> ascii ? "~" : "▎";
            case DELETED -> ascii ? "_" : "▁";
        };
    }

    static String role(LineHunks.Kind kind) {
        return switch (kind) {
            case ADDED -> "vcs-added";
            case MODIFIED -> "vcs-modified";
            case DELETED -> "vcs-deleted";
        };
    }
}
