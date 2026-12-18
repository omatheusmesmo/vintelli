package dev.omatheusmesmo.vintelli.tui;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.vintelli.api.search.ProjectSearch;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.keymap.Keymap;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;

/**
 * Measures the frame time of the project tree against the number of rows below the viewport: one 120x36 frame of the
 * whole shell with a flat project of 100, 1,000 and 5,000 files. Every cell reports the wall-clock time and the CPU
 * time of the measuring thread, so a loaded machine does not hide the work behind preemption.
 *
 * <p>Run on demand from the repository root:
 * {@code ./mvnw -pl vintelli-tui -am test -Dtest=ProjectTreeFrameBenchmark}. The class name avoids the surefire
 * {@code *Test} pattern, so CI never executes it.
 */
public final class ProjectTreeFrameBenchmark {

    private static final Rect AREA = new Rect(0, 0, 120, 36);

    private static final int[] SIZES = {100, 1_000, 5_000};

    private static final int WARMUP = 20;

    private static final int ITERATIONS = 60;

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    @TempDir
    Path project;

    private ProjectTreeFrameBenchmark() {
    }

    @Test
    void measuresFrameTimeAgainstRows() throws Exception {
        StringBuilder report = new StringBuilder("\nProject tree frame benchmark (120x36, warm ")
                .append(WARMUP).append(", ").append(ITERATIONS).append(" iterations, median/min):\n");
        for (int size : SIZES) {
            Path root = Files.createDirectories(project.resolve("rows-" + size));
            for (int index = 0; index < size; index++) {
                Files.writeString(root.resolve("File" + index + ".java"), "class File" + index + " {}");
            }
            VintelliShell shell = shell(root);
            long[][] samples = measure(() -> render(shell));
            report.append(String.format("  %6d rows  wall median %8.3f ms  min %8.3f ms   cpu median %8.3f ms  min %8.3f ms%n",
                    size, median(samples[0]), samples[0][0] / 1_000_000.0, median(samples[1]),
                    samples[1][0] / 1_000_000.0));
        }
        System.out.println(report);
    }

    private static void render(VintelliShell shell) {
        Buffer buffer = Buffer.empty(AREA);
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(shell.themes().engine());
        shell.root().render(Frame.forTesting(buffer), AREA, context);
    }

    private VintelliShell shell(Path root) {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        List<ToolWindow> windows = new ArrayList<>(new ToolWindowRegistry(List.of(
                new RunToolWindow(() -> themes), new TerminalToolWindow(() -> themes),
                new ProblemsToolWindow(() -> themes), new AcpAgentsToolWindow(() -> themes))).toolWindows());
        windows.add(new BuiltinEditor(root, null, () -> null));
        ToolWindowRegistry registry = new ToolWindowRegistry(windows);
        VintelliShell shell = new VintelliShell(ShellConfig.of(registry.toolWindows(), new ShellState(), themes)
                .withKeymapSupplier(() -> Keymap.defaultKeymap(registry.toolWindows()))
                .withProjectSearch(search(root)));
        shell.frameDrawn();
        shell.refreshProjectTree();
        return shell;
    }

    private static ProjectSearch search(Path root) {
        return new ProjectSearch() {
            @Override
            public SearchTask files(String query, Consumer<List<FileMatch>> results) {
                return task();
            }

            @Override
            public SearchTask text(String query, boolean regex, Consumer<List<TextMatch>> results) {
                return task();
            }

            @Override
            public List<Path> listFiles() {
                List<Path> out = new ArrayList<>();
                try (var walk = Files.walk(root)) {
                    walk.filter(Files::isRegularFile).forEach(path -> out.add(root.relativize(path)));
                } catch (Exception unreadable) {
                    return List.of();
                }
                out.sort(java.util.Comparator.comparing(Path::toString));
                return List.copyOf(out);
            }

            @Override
            public List<Path> listDirectories() {
                List<Path> out = new ArrayList<>();
                try (var walk = Files.walk(root)) {
                    walk.filter(Files::isDirectory).filter(path -> !path.equals(root))
                            .forEach(path -> out.add(root.relativize(path)));
                } catch (Exception unreadable) {
                    return List.of();
                }
                return List.copyOf(out);
            }
        };
    }

    private static ProjectSearch.SearchTask task() {
        return new ProjectSearch.SearchTask() {
            @Override
            public void cancel() {
            }

            @Override
            public boolean cancelled() {
                return false;
            }

            @Override
            public CompletionStage<Void> completion() {
                return CompletableFuture.completedFuture(null);
            }
        };
    }

    private static double median(long[] samples) {
        return samples[samples.length / 2] / 1_000_000.0;
    }

    private static long[][] measure(Runnable action) {
        for (int index = 0; index < WARMUP; index++) {
            action.run();
        }
        long[] wall = new long[ITERATIONS];
        long[] cpu = new long[ITERATIONS];
        for (int index = 0; index < ITERATIONS; index++) {
            long cpuStart = THREADS.getCurrentThreadCpuTime();
            long start = System.nanoTime();
            action.run();
            wall[index] = System.nanoTime() - start;
            cpu[index] = THREADS.getCurrentThreadCpuTime() - cpuStart;
        }
        Arrays.sort(wall);
        Arrays.sort(cpu);
        return new long[][] {wall, cpu};
    }
}
