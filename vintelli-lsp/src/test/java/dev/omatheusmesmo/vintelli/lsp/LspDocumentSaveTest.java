package dev.omatheusmesmo.vintelli.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability.Diagnostic;

class LspDocumentSaveTest {

    @TempDir
    Path workspace;

    private final List<Path> published = new CopyOnWriteArrayList<>();

    @Test
    void aSaveSendsTheNewTextAndTheSaveAndPublishesTheProblemsOfIt() throws Exception {
        Path file = write("Fake.java", "class Fake {}");
        Path trace = write("save.trace", "");
        try (LspClient client = client(trace, "--diagnose-on-save", "--save-options")) {
            client.onDiagnosticsPublished(published::add);
            assertEquals(List.of(), errors(client, file));

            Files.writeString(file, "class Fake { save-error }");
            published.clear();
            client.documentSaved(file);
            await(() -> published.contains(file.toAbsolutePath()) && errors(client, file).size() == 1);

            Files.writeString(file, "class Fake {}");
            published.clear();
            client.documentSaved(file);
            client.documentSaved(file);
            await(() -> !published.isEmpty() && errors(client, file).isEmpty());
            await(() -> count(trace, "didSave text=true") == 3);
        }
        List<String> sent = Files.readAllLines(trace).stream()
                .filter(line -> line.startsWith("didChange version") || line.startsWith("didSave text"))
                .toList();
        assertEquals(List.of("didChange version 2", "didSave text=true", "didChange version 3", "didSave text=true",
                "didChange version 4", "didSave text=true"), sent);
    }

    @Test
    void savingOneFileClearsTheErrorItCausedInAnotherOpenFile() throws Exception {
        Path user = write("User.java", "class User { uses-missing }");
        Path missing = write("Missing.java", "class Missing {}");
        try (LspClient client = client(write("two.trace", ""), "--diagnose-on-save", "--save-options")) {
            assertEquals(1, errors(client, user).size());
            assertEquals(List.of(), errors(client, missing));

            Files.writeString(missing, "class Missing { declares-missing }");
            client.documentSaved(missing);

            await(() -> errors(client, user).isEmpty());
        }
    }

    @Test
    void aBareSyncKindGetsTheSaveWithoutTheText() throws Exception {
        Path file = write("Fake.java", "class Fake {}");
        Path trace = write("bare.trace", "");
        try (LspClient client = client(trace)) {
            assertFalse(client.diagnostics(file).isFailure());

            client.documentSaved(file);

            await(() -> count(trace, "didSave text=false") == 1);
            assertEquals(1, count(trace, "didSaveSupport true"));
        }
    }

    @Test
    void aServerThatTakesNoSaveStillGetsTheNewText() throws Exception {
        Path file = write("Fake.java", "class Fake {}");
        Path trace = write("nosave.trace", "");
        try (LspClient client = client(trace, "--no-save")) {
            assertFalse(client.diagnostics(file).isFailure());

            client.documentSaved(file);

            await(() -> count(trace, "didChange version 2") == 1);
        }
        assertFalse(Files.readString(trace).contains("didSave text"), Files.readString(trace));
    }

    @Test
    void aSaveNeverStartsTheServer() throws Exception {
        Path file = write("Fake.java", "class Fake {}");
        Path trace = write("idle.trace", "");
        try (LspClient client = client(trace)) {
            client.documentSaved(file);
        }
        assertEquals("", Files.readString(trace));
    }

    @Test
    void aSaveWhileTheServerStartsReachesItOnceItIsUp() throws Exception {
        Path file = write("Fake.java", "class Fake {}");
        Path trace = write("starting.trace", "");
        try (LspClient client = client(trace, "--slow-initialize", "--save-options")) {
            CompletableFuture<?> starting = CompletableFuture.supplyAsync(() -> client.hover(file, 0, 0));
            await(() -> count(trace, "initialize") == 1);

            client.documentSaved(file);

            await(() -> count(trace, "didSave text=true") == 1);
            starting.get(30, TimeUnit.SECONDS);
        }
    }

    private Path write(String name, String content) throws IOException {
        return Files.writeString(workspace.resolve(name), content);
    }

    private static List<Diagnostic> errors(LspClient client, Path file) {
        CapabilityResult<List<Diagnostic>> result = client.diagnostics(file);
        assertFalse(result.isFailure(), result.toString());
        return ((CapabilityResult.Ok<List<Diagnostic>>) result).value();
    }

    private static int count(Path trace, String line) {
        try {
            return (int) Files.readAllLines(trace).stream().filter(line::equals).count();
        } catch (IOException unreadable) {
            return 0;
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean());
    }

    private LspClient client(Path trace, String... flags) throws URISyntaxException {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java")
                .toString(), "-cp", FakeLspServer.classpath(), FakeLspServer.class.getName(), "--trace",
                trace.toString()));
        command.addAll(List.of(flags));
        LspProfileConfig.Profile profile = new StaticProfileConfig.StaticProfile(command,
                Optional.of(workspace.toString()), Optional.empty());
        return new LspClient(new StaticProfileConfig.StaticConfig(Optional.empty(), Map.of("unit", profile)));
    }
}
