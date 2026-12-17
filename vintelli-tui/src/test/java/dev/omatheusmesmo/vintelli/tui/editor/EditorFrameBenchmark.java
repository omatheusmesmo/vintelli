package dev.omatheusmesmo.vintelli.tui.editor;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.widgets.input.TextArea;
import dev.tamboui.widgets.input.TextAreaState;
import dev.tamboui.widgets.syntax.SyntaxTheme;

/**
 * Measures the per-frame work of the built-in editor against the document size: a steady frame, a caret move, a
 * keystroke and a dirty check, each rendered at 100x30 cells into a fresh buffer with no terminal and no backend,
 * like the spike 30 harness. Every cell reports the wall-clock time and the CPU time of the measuring thread, so a
 * loaded machine does not hide the work behind preemption.
 *
 * <p>Run on demand from the repository root:
 * {@code ./mvnw -pl vintelli-tui -am test -Dtest=EditorFrameBenchmark}. The class name avoids the surefire
 * {@code *Test} pattern, so CI never executes it.
 */
public final class EditorFrameBenchmark {

    private static final int COLUMN_WIDTH = 100;

    private static final int ROW_HEIGHT = 30;

    private static final int[] SIZES = {2_000, 20_000};

    private static final int WARMUP = 20;

    private static final int ITERATIONS = 60;

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private EditorFrameBenchmark() {
    }

    /**
     * Prints the table for 2,000 and 20,000 lines.
     *
     * @param args ignored
     */
    public static void main(String[] args) {
        System.out.println(runTable());
    }

    @Test
    void measuresFrameWorkAgainstDocumentSize() {
        System.out.println(runTable());
    }

    private static String runTable() {
        StringBuilder report = new StringBuilder("\nEditor frame benchmark (renderer-only, 100x30, warm ")
                .append(WARMUP).append(", ").append(ITERATIONS).append(" iterations, median/min):\n");
        for (int size : SIZES) {
            report.append("  lines ").append(size).append('\n');
            measureDocument(size, report);
        }
        return report.toString();
    }

    private static void measureDocument(int lineCount, StringBuilder report) {
        String source = syntheticSource(lineCount);
        Rect area = new Rect(0, 0, COLUMN_WIDTH, ROW_HEIGHT);
        TextAreaState state = new TextAreaState(source);
        state.moveCursorToStart();
        EditorSyntaxHighlighter highlighter = new EditorSyntaxHighlighter();
        TextArea editor = TextArea.builder().highlighter(highlighter, "java").build();
        highlighter.highlight(source, "java", Style.EMPTY, SyntaxTheme.DEFAULTS);
        EditorDocument document = new EditorDocument(Path.of("Bench.java"), source, source);

        report.append(String.format("  document chars %d%n", source.length()));
        reportCell(report, "steady frame", measure(() -> {
            highlighter.setCaret(state.cursorRow(), state.cursorCol());
            editor.render(area, Buffer.empty(area), state);
        }));
        boolean[] down = {true};
        reportCell(report, "caret move + render", measure(() -> {
            if (down[0]) {
                state.moveCursorUp();
            } else {
                state.moveCursorDown();
            }
            down[0] = !down[0];
            highlighter.setCaret(state.cursorRow(), state.cursorCol());
            editor.render(area, Buffer.empty(area), state);
        }));
        reportCell(report, "keystroke + render", measure(() -> {
            state.insert('x');
            highlighter.setCaret(state.cursorRow(), state.cursorCol());
            editor.render(area, Buffer.empty(area), state);
        }));
        reportCell(report, "dirty check on an unchanged document", measure(document::dirty));
    }

    private static void reportCell(StringBuilder report, String label, long[][] samples) {
        report.append(String.format("    %-42s wall median %9.3f ms  min %9.3f ms   cpu median %9.3f ms  min %9.3f ms%n",
                label, median(samples[0]), samples[0][0] / 1_000_000.0, median(samples[1]), samples[1][0] / 1_000_000.0));
    }

    private static double median(long[] samples) {
        return samples[samples.length / 2] / 1_000_000.0;
    }

    private static long[][] measure(Runnable action) {
        for (int i = 0; i < WARMUP; i++) {
            action.run();
        }
        long[] wall = new long[ITERATIONS];
        long[] cpu = new long[ITERATIONS];
        for (int i = 0; i < ITERATIONS; i++) {
            long cpuStart = THREADS.getCurrentThreadCpuTime();
            long start = System.nanoTime();
            action.run();
            wall[i] = System.nanoTime() - start;
            cpu[i] = THREADS.getCurrentThreadCpuTime() - cpuStart;
        }
        Arrays.sort(wall);
        Arrays.sort(cpu);
        return new long[][] {wall, cpu};
    }

    private static String syntheticSource(int lineCount) {
        List<String> lines = new ArrayList<>();
        lines.add("package dev.omatheusmesmo.vintelli.bench;");
        int index = 0;
        while (lines.size() < lineCount) {
            String name = "Generated" + (++index);
            lines.add("/** Generated class " + name + " for the benchmark corpus. */");
            lines.add("final class " + name + " {");
            lines.add("    private static final String LABEL_" + index + " = \"constant-" + index + "\";");
            lines.add("    /* block comment around the generated field */");
            lines.add("    private long field_" + index + " = " + index + "L;");
            lines.add("    long compute_" + index + "(int a, double b) {");
            lines.add("        if (field_" + index + " > 0 && b < 1.0) {");
            lines.add("            return (long) (a * b) + field_" + index + ";");
            lines.add("        }");
            lines.add("        return -1;");
            lines.add("    }");
            lines.add("}");
        }
        while (lines.size() > lineCount) {
            lines.remove(lines.size() - 1);
        }
        return String.join("\n", lines);
    }
}
