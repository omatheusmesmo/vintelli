package dev.omatheusmesmo.vintelli.tui.search;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.api.search.ProjectSearch.FileMatch;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch.TextMatch;
import dev.omatheusmesmo.vintelli.tui.OverlayInput;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcon;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.widgets.Clear;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.BorderType;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.paragraph.Paragraph;

/** Immediate-mode renderer and keyboard handler for project search. */
public final class ProjectSearchOverlay {
    private static final Style SELECTED = Style.create().reversed().bold();
    private static final Style NAME = Style.create().bold();
    private static final Style DIRECTORY = Style.create().dim();
    private static final String FIELD_SEPARATOR = " ";
    private static final String ELLIPSIS = "…";
    private static final int EXCERPT_RESERVE = 32;

    private final ProjectSearchController controller;
    private final FileIcons icons;

    public ProjectSearchOverlay(ProjectSearchModel model, FileIcons icons) {
        this.controller = new ProjectSearchController(model);
        this.icons = Objects.requireNonNull(icons, "icons");
    }

    /** Returns the confirmed path and zero-based line, or empty when consumed without confirmation. */
    public Optional<Target> handleKey(KeyEvent key) {
        return controller.press(OverlayInput.key(key), key.codePoint()).map(ProjectSearchOverlay::target);
    }

    public void render(Frame frame, Rect area) {
        Optional<ProjectSearchController.Placement> placed = controller.place(OverlayInput.region(area));
        if (placed.isEmpty()) {
            return;
        }
        ProjectSearchController.Placement placement = placed.get();
        ProjectSearchModel.View view = placement.view();
        Rect panel = OverlayInput.rect(placement.panel());
        frame.renderWidget(Clear.INSTANCE, panel);
        String title = view.mode() == ProjectSearchModel.Mode.FILES ? "Go to File" : "Find in Files";
        Block block = Block.builder().title(title).borders(Borders.ALL).borderType(BorderType.ROUNDED).build();
        frame.renderWidget(block, panel);
        Rect inner = OverlayInput.rect(placement.inner());
        List<Line> lines = new ArrayList<>();
        String prompt = view.mode() == ProjectSearchModel.Mode.TEXT && view.regex() ? "> /" : "> ";
        lines.add(Line.from(Span.styled(prompt + view.query(), Style.create().bold())));
        int visibleRows = placement.visibleRows();
        int first = placement.first();
        int size = view.mode() == ProjectSearchModel.Mode.FILES ? view.files().size() : view.text().size();
        if (size == 0 && visibleRows > 0) {
            String message = view.error() != null ? view.error()
                    : view.searching() ? "Searching…" : "No results";
            lines.add(Line.from(Span.styled(fit(message, inner.width()), Style.create().dim())));
        } else if (view.mode() == ProjectSearchModel.Mode.FILES) {
            appendFiles(lines, view.files(), first, visibleRows, view.selected(), inner.width());
            appendIncomplete(lines, inner, view.error());
        } else {
            appendText(lines, view.text(), first, visibleRows, view.selected(), inner.width());
            appendIncomplete(lines, inner, view.error());
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(), inner);
    }

    /** Selects a result on click and opens it on a second click. */
    public Optional<Target> handleMouse(MouseEvent event) {
        return controller.pointer(event.x(), event.y(), event.isClick(), OverlayInput.scrollDirection(event),
                System.nanoTime()).map(ProjectSearchOverlay::target);
    }

    private static Target target(ProjectSearchController.Target target) {
        return new Target(target.file(), target.line());
    }

    private void appendFiles(List<Line> lines, List<FileMatch> results, int first, int count, int selected,
            int width) {
        for (int row = 0; row < count && first + row < results.size(); row++) {
            Path file = results.get(first + row).file();
            FileIcon icon = icons.iconFor(file.toString());
            lines.add(resultRow(icon, new Row(fileName(file), directoryOf(file), "", ""), width,
                    (first + row) == selected));
        }
    }

    private void appendText(List<Line> lines, List<TextMatch> results, int first, int count, int selected,
            int width) {
        for (int row = 0; row < count && first + row < results.size(); row++) {
            TextMatch match = results.get(first + row);
            FileIcon icon = icons.iconFor(match.file().toString());
            Row text = new Row(fileName(match.file()), directoryOf(match.file()),
                    ":" + (match.line() + 1) + ":", match.text().strip());
            lines.add(resultRow(icon, text, width, (first + row) == selected));
        }
    }

    private Line resultRow(FileIcon icon, Row row, int width, boolean chosen) {
        Span marker = chosen ? Span.styled(icon.symbol(icons.mode()), SELECTED) : icon.span(icons.mode());
        List<Span> spans = new ArrayList<>();
        spans.add(marker);
        spans.addAll(labelSpans(row, labelWidth(icon, width), chosen));
        return Line.from(spans);
    }

    /**
     * The name whole in bold, then the directory in dim text cut in its middle, then the
     * location and the excerpt. The directory yields the room first, keeping
     * {@link #EXCERPT_RESERVE} cells for the excerpt, and the name is cut only when it alone
     * is wider than the row.
     */
    private static List<Span> labelSpans(Row row, int width, boolean chosen) {
        int separator = CharWidth.of(FIELD_SEPARATOR);
        String name = fit(row.name(), width);
        List<Span> spans = new ArrayList<>();
        spans.add(Span.styled(FIELD_SEPARATOR + name, style(chosen, NAME)));
        int left = width - CharWidth.of(name);
        String directory = directoryText(row, left);
        if (!directory.isEmpty()) {
            spans.add(Span.styled(FIELD_SEPARATOR + directory, style(chosen, DIRECTORY)));
            left -= separator + CharWidth.of(directory);
        }
        int locationWidth = separator + CharWidth.of(row.location());
        if (!row.location().isEmpty() && left >= locationWidth) {
            spans.add(Span.styled(FIELD_SEPARATOR + row.location(), style(chosen, Style.create())));
            left -= locationWidth;
        }
        if (!row.excerpt().isEmpty() && left > separator) {
            spans.add(Span.styled(FIELD_SEPARATOR + fit(row.excerpt(), left - separator),
                    style(chosen, Style.create())));
        }
        return spans;
    }

    private static String directoryText(Row row, int room) {
        if (row.directory().isEmpty()) {
            return "";
        }
        int width = room - CharWidth.of(FIELD_SEPARATOR) - reservedTailWidth(row);
        if (width <= 0) {
            return "";
        }
        return CharWidth.truncateWithEllipsis(row.directory(), width, ELLIPSIS, CharWidth.TruncatePosition.MIDDLE);
    }

    private static int reservedTailWidth(Row row) {
        int separator = CharWidth.of(FIELD_SEPARATOR);
        int location = row.location().isEmpty() ? 0 : separator + CharWidth.of(row.location());
        int excerpt = row.excerpt().isEmpty()
                ? 0
                : separator + Math.min(CharWidth.of(row.excerpt()), EXCERPT_RESERVE);
        return location + excerpt;
    }

    private static Style style(boolean chosen, Style base) {
        return chosen ? SELECTED : base;
    }

    private int labelWidth(FileIcon icon, int width) {
        return Math.max(0, width - icon.symbolWidth(icons.mode()) - CharWidth.of(FIELD_SEPARATOR));
    }

    private static String fileName(Path file) {
        Path name = file.getFileName();
        return name == null ? displayPath(file) : name.toString();
    }

    private static String directoryOf(Path file) {
        Path parent = file.getParent();
        return parent == null ? "" : displayPath(parent);
    }

    private static String displayPath(Path file) {
        return file.toString().replace('\\', '/');
    }

    private static String fit(String value, int width) {
        if (width <= 0) return "";
        return CharWidth.of(value) <= width ? value : CharWidth.substringByWidth(value, width);
    }

    /** Results already on screen stay visible; the failure surfaces as a trailing line. */
    private void appendIncomplete(List<Line> lines, Rect inner, String error) {
        if (error == null || lines.size() >= inner.height()) {
            return;
        }
        lines.add(Line.from(Span.styled(fit("Results may be incomplete: " + error, inner.width()),
                Style.create().dim())));
    }

    public record Target(Path file, int line) { }

    private record Row(String name, String directory, String location, String excerpt) { }
}
