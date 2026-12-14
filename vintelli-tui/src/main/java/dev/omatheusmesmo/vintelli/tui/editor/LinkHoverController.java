package dev.omatheusmesmo.vintelli.tui.editor;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import dev.omatheusmesmo.vintelli.api.ShellEditorPalette;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability.SourceRange;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.ColorConverter;
import dev.tamboui.style.Style;
import dev.tamboui.text.CharWidth;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.widgets.input.TextAreaState;

/**
 * Underlines the symbol under the pointer while Ctrl is held, as IntelliJ does, and shows the first line of its
 * documentation beside it. A motion with Ctrl over an identifier underlines it at once with the {@code editor-link}
 * role and asks the hover provider after the debounce, on a virtual thread; the answer reaches the render thread
 * through {@code deliver} and is drawn on the row below the symbol, or above it on the last visible row, with the
 * {@code editor-link-summary} role. A motion without Ctrl, a motion off every identifier or off the text clears the
 * link. Moving within the same symbol keeps the link and its answer. An answer that arrives after the pointer or the
 * text moved is dropped.
 */
public final class LinkHoverController {

    static final String LINK_ROLE = "editor-link";
    static final String SUMMARY_ROLE = "editor-link-summary";

    private final CapabilityRegistry registry;
    private final BuiltinEditor editor;
    private final Consumer<Runnable> deliver;
    private final Duration debounce;
    private final AtomicLong ticket = new AtomicLong();
    private Link link;

    /**
     * @param deliver hands an update to the render thread, which applies it on its next pass
     */
    public LinkHoverController(CapabilityRegistry registry, BuiltinEditor editor, Consumer<Runnable> deliver) {
        this(registry, editor, deliver, UsageHighlightController.DEBOUNCE);
    }

    LinkHoverController(CapabilityRegistry registry, BuiltinEditor editor, Consumer<Runnable> deliver,
            Duration debounce) {
        this.registry = registry;
        this.editor = editor;
        this.deliver = deliver;
        this.debounce = debounce;
    }

    /**
     * @return true when Ctrl is held without Alt or Shift, the same keys as Ctrl+click
     */
    static boolean ctrlOnly(KeyModifiers modifiers) {
        return modifiers.ctrl() && !modifiers.alt() && !modifiers.shift();
    }

    /**
     * Reports the document position under a Ctrl motion. Off an identifier the link is cleared.
     *
     * @return whether the underline or the summary changed, so the frame has to be drawn again
     */
    boolean pointerAt(EditorDocument document, int row, int column) {
        synchronized (editor) {
            if (document == null) {
                return clear();
            }
            CompletionSite site = new CompletionSite(document.file(), document.text(), row, column);
            Optional<SourceRange> symbol = symbolAt(site.line(), row, column);
            if (symbol.isEmpty()) {
                return clear();
            }
            if (link != null && link.sameSymbol(site, symbol.get())) {
                return false;
            }
            long issued = ticket.incrementAndGet();
            link = new Link(site, symbol.get(), "");
            schedule(issued, site);
            return true;
        }
    }

    /**
     * Drops the link and any answer still on its way.
     *
     * @return whether a link was shown
     */
    boolean clear() {
        synchronized (editor) {
            if (link == null) {
                return false;
            }
            ticket.incrementAndGet();
            link = null;
            return true;
        }
    }

    /**
     * Paints the underline and, once the answer arrived, the summary, while the document still is the one the link was
     * made for.
     */
    void paint(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        synchronized (editor) {
            if (link == null || area.isEmpty() || !sameDocument(document, link.site())) {
                return;
            }
            Style style = EditorElement.roleStyle(context, LINK_ROLE);
            ShellEditorPalette palette = editor.palette();
            Color plain = ColorConverter.INSTANCE.convert(palette.background()).orElse(null);
            UsageHighlightController.paint(buffer, area, document, link.symbol(), style, plain);
            if (!link.summary().isEmpty()) {
                paintSummary(buffer, area, document, context);
            }
        }
    }

    static Optional<SourceRange> symbolAt(String line, int row, int column) {
        if (column < 0 || column >= line.length() || !Character.isJavaIdentifierPart(line.charAt(column))) {
            return Optional.empty();
        }
        int start = column;
        while (start > 0 && Character.isJavaIdentifierPart(line.charAt(start - 1))) {
            start--;
        }
        int end = column;
        while (end < line.length() && Character.isJavaIdentifierPart(line.charAt(end))) {
            end++;
        }
        if (!Character.isJavaIdentifierStart(line.charAt(start))) {
            return Optional.empty();
        }
        return Optional.of(new SourceRange(row, start, row, end));
    }

    static String firstLine(List<HoverText.Row> rows) {
        return rows.stream()
                .map(row -> row.pieces().stream().map(HoverText.Piece::text).collect(Collectors.joining()).strip())
                .filter(line -> !line.isEmpty())
                .findFirst()
                .orElse("");
    }

    private void schedule(long issued, CompletionSite site) {
        Thread.ofVirtual().name("vintelli-link-hover").start(() -> {
            try {
                Thread.sleep(debounce);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (ticket.get() != issued) {
                return;
            }
            CapabilityResult<List<HoverText.Row>> result = HoverRequest.rows(registry, site);
            deliver.accept(() -> receive(issued, site, result));
        });
    }

    private void receive(long issued, CompletionSite requested, CapabilityResult<List<HoverText.Row>> result) {
        synchronized (editor) {
            if (ticket.get() != issued || link == null || !sameDocument(editor.document(), requested)) {
                return;
            }
            if (result instanceof CapabilityResult.Ok<List<HoverText.Row>> ok) {
                link = link.withSummary(firstLine(ok.value()));
            }
        }
    }

    private void paintSummary(Buffer buffer, Rect area, EditorDocument document, RenderContext context) {
        SourceRange symbol = link.symbol();
        TextAreaState state = document.state();
        int viewRow = document.viewRow(symbol.startLine());
        int screenRow = viewRow - state.scrollRow();
        if (viewRow < 0 || screenRow < 0 || screenRow >= area.height()) {
            return;
        }
        String line = state.getLine(viewRow);
        int from = Math.clamp(state.scrollCol(), 0, line.length());
        int left = area.x() + CharWidth.of(line.substring(from, Math.clamp(symbol.startColumn(), from, line.length())));
        int right = area.x() + area.width();
        int row = screenRow + 1 < area.height() ? screenRow + 1 : screenRow - 1;
        if (left >= right || row < 0) {
            return;
        }
        int y = area.y() + row;
        Style style = EditorElement.roleStyle(context, SUMMARY_ROLE);
        buffer.setString(left, y, " ".repeat(right - left), style);
        buffer.setString(left, y, CharWidth.substringByWidth(" " + link.summary(), right - left), style);
    }

    private static boolean sameDocument(EditorDocument document, CompletionSite site) {
        return document != null && document.file().equals(site.file()) && document.text().equals(site.text());
    }

    private record Link(CompletionSite site, SourceRange symbol, String summary) {

        boolean sameSymbol(CompletionSite other, SourceRange range) {
            return site.file().equals(other.file()) && site.text().equals(other.text()) && symbol.equals(range);
        }

        Link withSummary(String value) {
            return new Link(site, symbol, value);
        }
    }
}
