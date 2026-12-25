package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import io.quarkus.test.junit.QuarkusIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Starts the packaged runner (the Mandrel image under {@code -Dnative}, the
 * runnable jar otherwise) with no arguments and with the {@code --tui} alias,
 * and drives it headlessly through TamboUI's Recording and Playback. A VHS tape
 * waits for the tool window tabs and then quits, and the frames are written to
 * an asciinema cast. A second tape runs a controlled local Maven wrapper and
 * observes the Run states and completion effects in those recorded frames.
 * TamboUI resolves its
 * terminal backend through the ServiceLoader, which the native build disables,
 * so a missing provider registration shows at startup as
 * {@code none could be initialized}. Recording wraps the backend the provider
 * created, so that path is still exercised, and no TTY is needed.
 */
@QuarkusIntegrationTest
class VintelliTuiStartupIT {

    private static final long EXIT_TIMEOUT_SECONDS = 120;
    private static final long RECORD_DURATION_MILLIS = 100_000;
    private static final long FIRST_FRAME_BUDGET_JVM_MILLIS = 2_000;
    private static final long FIRST_FRAME_BUDGET_NATIVE_MILLIS = 1_000;
    private static final long FIRST_FRAME_TIMEOUT_MILLIS = 60_000;
    private static final String TOOL_WINDOW_MARKER = "Terminal";
    private static final String FIRST_FRAME_MARKER = "First frame drawn";
    private static final String TAPE = """
            Wait@60s /Terminal/
            Sleep 500ms
            Ctrl+C
            """;
    private static final String RUN_TAPE = """
            Wait@60s /Terminal/
            Alt+4
            Wait@60s /Configurations/
            Enter
            Wait@60s /%s/
            Wait@60s /Rerun/
            Ctrl+C
            """;
    private static final Pattern NERD_GLYPH = Pattern.compile("[\\uE000-\\uF8FF]|\\\\u[eEfF][0-9a-fA-F]{3}");
    private static final String OSC_SET = "\u001b]11;#";
    private static final String OSC_RESET = "\u001b]111";
    private static final List<String> TERMINAL_ENVIRONMENT = List.of("TERM", "TERM_PROGRAM", "SSH_CONNECTION", "SSH_CLIENT",
            "SSH_TTY", "KITTY_WINDOW_ID", "GHOSTTY_RESOURCES_DIR", "WEZTERM_EXECUTABLE");
    private static final List<String> BACKEND_FAILURES = List.of(
            "BackendProvider", "none could be initialized", "cannot start the TUI");

    @TempDir
    Path workDir;

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void theTuiStartsAndDrawsItsToolWindowsThroughTapePlayback(boolean explicitTui) throws Exception {
        Recorded recorded = record(Map.of(), explicitTui, "startup");
        for (String failure : BACKEND_FAILURES) {
            assertFalse(recorded.report().contains(failure), "The TUI reported a backend failure\n" + recorded.report());
        }
        assertTrue(recorded.exited(), "The TUI did not exit within " + EXIT_TIMEOUT_SECONDS + "s\n" + recorded.report());
        assertTrue(recorded.castExists(), "No cast was recorded\n" + recorded.report());
        assertTrue(recorded.cast().contains(TOOL_WINDOW_MARKER), "The TUI never drew its tool windows\n" + recorded.report());
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void thePackagedRunSurfacesAndCompletionEffectsFollowTheProcessOutcome(int exitCode) throws Exception {
        Path project = Files.createDirectories(workDir.resolve("run-fixture-" + exitCode));
        Files.writeString(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>dev.vintelli.test</groupId>
                  <artifactId>run-motion-fixture</artifactId>
                  <version>1</version>
                </project>
                """);
        boolean windows = windows();
        Path wrapper = project.resolve(windows ? "mvnw.cmd" : "mvnw");
        if (windows) {
            Files.writeString(wrapper, """
                    @echo off
                    exit /b %VINTELLI_RUN_EXIT_CODE%
                    """);
        } else {
            Files.writeString(wrapper, """
                    #!/bin/sh
                    exit "$VINTELLI_RUN_EXIT_CODE"
                    """);
            Files.setPosixFilePermissions(wrapper, EnumSet.of(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                    java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
        }

        String completion = exitCode == 0 ? "Succeeded" : "Failed";
        Path cast = workDir.resolve("run-motion-" + exitCode + ".cast");
        Path tape = Files.writeString(workDir.resolve("run-motion-" + exitCode + ".tape"),
                RUN_TAPE.formatted(completion));
        Path config = Files.createDirectories(workDir.resolve("run-motion-config-" + exitCode));
        List<String> options = List.of(
                "-Dtamboui.record=" + cast,
                "-Dtamboui.record.config=" + tape,
                "-Dtamboui.record.width=120",
                "-Dtamboui.record.height=40",
                "-Dtamboui.record.duration=" + RECORD_DURATION_MILLIS,
                "-Dquarkus.http.port=0",
                "-Dquarkus.log.file.enabled=false",
                "-Dvintelli.config.dir=" + config,
                "-Dvintelli.local.project-root=" + project,
                "-Dvintelli.motion=full");
        ProcessBuilder builder = new ProcessBuilder(runner(options));
        builder.environment().keySet().removeAll(TERMINAL_ENVIRONMENT);
        builder.environment().put("VINTELLI_RUN_EXIT_CODE", String.valueOf(exitCode));
        Process process = builder.start();
        process.getOutputStream().close();
        CompletableFuture<String> stdout = read(process.getInputStream());
        CompletableFuture<String> stderr = read(process.getErrorStream());
        boolean exited = process.waitFor(EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!exited) {
            process.destroyForcibly();
        }
        String out = stdout.get();
        String castText = Files.exists(cast) ? Files.readString(cast, StandardCharsets.UTF_8) : "";
        String report = describe(exited, process, out, stderr.get(), castText);

        assertTrue(exited, "The TUI did not exit within " + EXIT_TIMEOUT_SECONDS + "s\n" + report);
        assertTrue(castText.contains(completion + "   maven:compile"), "The completion header is missing\n" + report);
        assertTrue(castText.contains("Run · " + completion), "The completion is not visible on the Run tab\n" + report);
        assertTrue(castText.contains("Rerun"), "The completion effect never reached its settled frame\n" + report);
    }

    @ParameterizedTest
    @CsvSource({ "foot,1", "vt100,0" })
    void theTerminalBackgroundIsSetAndResetOnceOnATrustedTerminalOnly(String term, int expected) throws Exception {
        Recorded recorded = record(Map.of("TERM", term), false, "background-" + term);
        assertTrue(recorded.exited(), "The TUI did not exit within " + EXIT_TIMEOUT_SECONDS + "s\n" + recorded.report());
        assertEquals(expected, occurrences(recorded.stdout(), OSC_SET), "set sequences for TERM=" + term + "\n" + recorded.report());
        assertEquals(expected, occurrences(recorded.stdout(), OSC_RESET), "reset sequences for TERM=" + term + "\n" + recorded.report());
    }

    /**
     * The {@code auto} icon face reads the terminal of the running process. A
     * native image that evaluated that detection while it was built kept the
     * environment of the build machine and drew ASCII on every terminal, which
     * no JVM test can show. A terminal marker the image never saw must switch
     * the face to Nerd glyphs, and a basic terminal must keep ASCII.
     */
    @ParameterizedTest
    @CsvSource({ "KITTY_WINDOW_ID,1,true", "GHOSTTY_RESOURCES_DIR,/tmp,true", "TERM,dumb,false" })
    void theIconFaceFollowsTheTerminalOfTheRunningProcess(String variable, String value, boolean nerd) throws Exception {
        Recorded recorded = record(Map.of(variable, value), false, "icons-" + variable);
        assertTrue(recorded.exited(), "The TUI did not exit within " + EXIT_TIMEOUT_SECONDS + "s\n" + recorded.report());
        assertTrue(recorded.cast().contains(TOOL_WINDOW_MARKER), "The TUI never drew its tool windows\n" + recorded.report());
        assertEquals(nerd, drawsNerdGlyphs(recorded.cast()), "Nerd glyphs with " + variable + "=" + value + "\n" + recorded.report());
    }

    /**
     * Records the time from the process start to the first frame the application draws with this repository open. The
     * budget is 2 s on the JVM and 1 s on the native runner, and the measured value is printed so every run records
     * it. The JVM is measured through the launcher that {@code scripts/install.sh} writes, with its tuning flags and
     * AOT cache, because that is how an installed JVM build starts.
     */
    @Test
    void theFirstFrameIsDrawnWithinTheStartupBudget() throws Exception {
        boolean nativeRunner = nativeRunner();
        assumeFalse(!nativeRunner && windows(), "The JVM budget is measured through the bash launcher of install.sh");
        Path repository = Path.of("..").toAbsolutePath().normalize();
        Path tape = Files.writeString(workDir.resolve("budget.tape"), TAPE);
        Path cast = workDir.resolve("budget.cast");
        Path config = Files.createDirectories(workDir.resolve("budget-config"));
        Path log = workDir.resolve("budget.log");
        List<String> options = List.of(
                "-Dtamboui.record=" + cast,
                "-Dtamboui.record.config=" + tape,
                "-Dtamboui.record.width=120",
                "-Dtamboui.record.height=40",
                "-Dtamboui.record.duration=" + RECORD_DURATION_MILLIS,
                "-Dquarkus.http.port=0",
                "-Dquarkus.log.file.enabled=true",
                "-Dquarkus.log.file.level=INFO",
                "-Dquarkus.log.file.path=" + log,
                "-Dvintelli.config.dir=" + config);
        ProcessBuilder builder;
        if (nativeRunner) {
            builder = new ProcessBuilder(runner(options));
        } else {
            Map<String, String> installation = installEnvironment();
            builder = new ProcessBuilder(installLauncher(repository, installation).toString());
            builder.environment().putAll(installation);
            builder.environment().put("JDK_JAVA_OPTIONS", String.join(" ", options));
        }
        builder.command().add("--tui");
        builder.directory(repository.toFile());
        builder.environment().keySet().removeAll(TERMINAL_ENVIRONMENT);
        long started = System.nanoTime();
        Process process = builder.start();
        process.getOutputStream().close();
        CompletableFuture<String> stdout = read(process.getInputStream());
        CompletableFuture<String> stderr = read(process.getErrorStream());
        long firstFrameMillis = awaitMarker(process, log, FIRST_FRAME_MARKER, started);
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
        }
        long budget = nativeRunner ? FIRST_FRAME_BUDGET_NATIVE_MILLIS : FIRST_FRAME_BUDGET_JVM_MILLIS;
        String measured = "first frame after " + firstFrameMillis + " ms on the "
                + (nativeRunner ? "native" : "JVM") + " runner, budget " + budget + " ms";
        System.out.println(measured);
        assertTrue(firstFrameMillis >= 0 && firstFrameMillis <= budget,
                measured + "\n--- stdout ---\n" + output(stdout) + "\n--- stderr ---\n" + output(stderr));
    }

    private Map<String, String> installEnvironment() {
        return Map.of(
                "VINTELLI_BUILD_MODE", "jvm",
                "VINTELLI_REUSE_EXISTING_BUILD", "true",
                "VINTELLI_NONINTERACTIVE", "true",
                "VINTELLI_RUNTIME_DIR", workDir.resolve("install/runtime").toString(),
                "VINTELLI_SHELL_PROFILE", workDir.resolve("install/profile").toString(),
                "XDG_CACHE_HOME", workDir.resolve("install/cache").toString(),
                "JAVA_HOME", System.getProperty("java.home"));
    }

    private Path installLauncher(Path repository, Map<String, String> environment) throws Exception {
        Path prefix = workDir.resolve("install/bin");
        Path output = workDir.resolve("install.log");
        ProcessBuilder builder = new ProcessBuilder("bash", repository.resolve("scripts/install.sh").toString(),
                "--source", repository.toString(), "--prefix", prefix.toString(), "--force");
        builder.environment().putAll(environment);
        builder.redirectErrorStream(true);
        builder.redirectOutput(output.toFile());
        Process install = builder.start();
        install.getOutputStream().close();
        boolean finished = install.waitFor(EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!finished) {
            install.destroyForcibly();
        }
        String installed = Files.readString(output, StandardCharsets.UTF_8);
        assertTrue(finished && install.exitValue() == 0, "install.sh failed\n" + installed);
        assertTrue(installed.contains("JVM AOT cache created"), "install.sh made no AOT cache\n" + installed);
        return prefix.resolve("vintelli");
    }

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase().contains("windows");
    }

    /**
     * The milliseconds from {@code started} until {@code marker} reaches the file the application writes while it
     * runs, or -1 when the process is still running at the deadline or ends without it. The file is read from where
     * the last read stopped, so the cost of a poll does not grow with the file.
     */
    private static long awaitMarker(Process process, Path file, String marker, long started)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FIRST_FRAME_TIMEOUT_MILLIS);
        StringBuilder seen = new StringBuilder();
        long offset = 0;
        while (System.nanoTime() < deadline && process.isAlive()) {
            offset = readFrom(file, offset, seen);
            if (seen.indexOf(marker) >= 0) {
                return (System.nanoTime() - started) / 1_000_000;
            }
            Thread.sleep(5);
        }
        if (process.isAlive()) {
            return -1;
        }
        readFrom(file, offset, seen);
        return seen.indexOf(marker) >= 0 ? (System.nanoTime() - started) / 1_000_000 : -1;
    }

    private static long readFrom(Path file, long offset, StringBuilder seen) {
        try (var input = Files.newInputStream(file)) {
            input.skipNBytes(offset);
            byte[] chunk = input.readAllBytes();
            seen.append(new String(chunk, StandardCharsets.UTF_8));
            return offset + chunk.length;
        } catch (IOException unreadable) {
            return offset;
        }
    }

    private static String output(CompletableFuture<String> stream) {
        try {
            return stream.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "(interrupted)";
        } catch (ExecutionException | TimeoutException unread) {
            return "(not read: " + unread + ")";
        }
    }

    private static boolean nativeRunner() {
        String nativeRunner = System.getProperty("native.image.path");
        return nativeRunner != null && Files.isExecutable(Path.of(nativeRunner));
    }

    private static boolean drawsNerdGlyphs(String cast) {
        return NERD_GLYPH.matcher(cast).find();
    }

    private record Recorded(boolean exited, boolean castExists, String cast, String stdout, String report) {
    }

    private Recorded record(Map<String, String> environment, boolean explicitTui, String name) throws Exception {
        Path tape = Files.writeString(workDir.resolve(name + ".tape"), TAPE);
        Path cast = workDir.resolve(name + ".cast");
        Path config = Files.createDirectories(workDir.resolve("config-" + name));
        List<String> options = List.of(
                "-Dtamboui.record=" + cast,
                "-Dtamboui.record.config=" + tape,
                "-Dtamboui.record.width=120",
                "-Dtamboui.record.height=40",
                "-Dtamboui.record.duration=" + RECORD_DURATION_MILLIS,
                "-Dquarkus.http.port=0",
                "-Dquarkus.log.file.enabled=false",
                "-Dvintelli.config.dir=" + config);
        List<String> command = new ArrayList<>(runner(options));
        if (explicitTui) {
            command.add("--tui");
        }

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().keySet().removeAll(TERMINAL_ENVIRONMENT);
        builder.environment().putAll(environment);
        Process process = builder.start();
        process.getOutputStream().close();
        CompletableFuture<String> stdout = read(process.getInputStream());
        CompletableFuture<String> stderr = read(process.getErrorStream());
        boolean exited = process.waitFor(EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!exited) {
            process.destroyForcibly();
        }
        boolean castExists = Files.exists(cast);
        String castText = castExists ? Files.readString(cast, StandardCharsets.UTF_8) : "";
        String out = stdout.get();
        return new Recorded(exited, castExists, castText, out, describe(exited, process, out, stderr.get(), castText));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static String describe(boolean exited, Process process, String stdout, String stderr, String cast) {
        String tail = cast.length() > 4_000 ? cast.substring(cast.length() - 4_000) : cast;
        return "exit " + (exited ? process.exitValue() : "(killed)") + "\n--- stdout ---\n" + stdout
                + "\n--- stderr ---\n" + stderr + "\n--- cast tail ---\n" + tail;
    }

    static List<String> runner(List<String> options) {
        String nativeRunner = System.getProperty("native.image.path");
        List<String> command = new ArrayList<>();
        if (nativeRunner != null && Files.isExecutable(Path.of(nativeRunner))) {
            command.add(nativeRunner);
            command.addAll(options);
            return command;
        }
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(options);
        command.add("-jar");
        command.add(Path.of("target", "quarkus-app", "quarkus-run.jar").toAbsolutePath().toString());
        return command;
    }

    private static CompletableFuture<String> read(InputStream stream) {
        return CompletableFuture.supplyAsync(() -> {
            try (stream) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read the TUI output", e);
            }
        });
    }
}
