package dev.omatheusmesmo.vintelli.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.Location;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.SourcePosition;

/**
 * A definition in a library through the generic client and a real fake server process: the {@code jdt://} URI is kept
 * on the location and the class source is read with {@code java/classFileContents}.
 */
class LspLibrarySourceTest {

    private static final String MARKER = "library-marker";

    @TempDir
    Path workspace;

    @Test
    void aLibraryDefinitionKeepsItsUriAndItsSourceCanBeRead() throws Exception {
        Path traceFile = trace("library");
        Files.writeString(document(), "class Fake {}");
        try (LspClient client = new LspClient(config(fakeCommand(traceFile)))) {
            LspNavigationProvider provider = new LspNavigationProvider(client);

            List<Location> found = ok(provider.definition(
                    new SourcePosition(document(), FakeLspServer.LIBRARY_DEFINITION_LINE, 0)));

            Location library = found.getFirst();
            assertEquals(FakeLspServer.LIBRARY_TYPE_URI, library.externalUri());
            assertEquals(1, library.line());
            assertEquals(FakeLspServer.LIBRARY_SOURCE, ok(provider.externalSource(library)));
        }
        assertTraceContains(traceFile, "definition", "java/classFileContents");
    }

    @Test
    void aClassWithoutSourceFailsExplicitly() throws Exception {
        Path traceFile = trace("missing");
        Files.writeString(document(), "class Fake {}");
        try (LspClient client = new LspClient(config(fakeCommand(traceFile)))) {
            CapabilityResult<String> source = client.classFileContents("jdt://contents/unknown.class");

            assertTrue(source.isFailure(), source.toString());
            assertEquals("no source", source.failureOf().orElseThrow().reason());
        }
    }

    private Path document() {
        return workspace.resolve("Fake.java");
    }

    private Path trace(String name) throws IOException {
        Path trace = workspace.resolve(name + ".trace");
        Files.writeString(trace, "");
        return trace;
    }

    private static void assertTraceContains(Path traceFile, String... methods) throws IOException {
        String trace = Files.readString(traceFile);
        for (String method : methods) {
            assertTrue(trace.contains(method + "\n"), "the trace lacks " + method + ":\n" + trace);
        }
    }

    private List<String> fakeCommand(Path traceFile) throws IOException {
        try {
            List<String> command = new ArrayList<>();
            command.add(ProcessHandle.current().info().command().orElse("java"));
            command.add("-cp");
            command.add(FakeLspServer.classpath());
            command.add(FakeLspServer.class.getName());
            command.add("--trace");
            command.add(traceFile.toAbsolutePath().toString());
            command.add("--marker");
            command.add(MARKER);
            return command;
        } catch (URISyntaxException failure) {
            throw new IOException("cannot locate the fake server classpath", failure);
        }
    }

    private LspProfileConfig config(List<String> command) {
        LspProfileConfig.Profile profile = new StaticProfileConfig.StaticProfile(command,
                Optional.of(workspace.toString()), Optional.empty());
        return new StaticProfileConfig.StaticConfig(Optional.empty(), Map.of("unit", profile));
    }

    private static <V> V ok(CapabilityResult<V> result) {
        return ((CapabilityResult.Ok<V>) result).value();
    }
}
