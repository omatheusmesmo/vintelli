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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability.FoldRange;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability.Kind;

/** Folding ranges through the generic client and a real fake server process. */
class LspFoldingRangeTest {

    @TempDir
    Path workspace;

    @Test
    void theRangesKeepTheirLinesAndKinds() throws Exception {
        Path file = Files.writeString(workspace.resolve("Demo.java"), "class Demo {}");
        Path traceFile = trace("folding");
        try (LspClient client = new LspClient(config(fakeCommand(traceFile)))) {
            CapabilityResult<List<FoldRange>> result = new LspNavigationProvider(client)
                    .foldingRanges(file, "class Demo {}");

            assertEquals(List.of(new FoldRange(0, 2, Kind.COMMENT), new FoldRange(3, 4, Kind.IMPORTS),
                    new FoldRange(5, 8, Kind.REGION)), ((CapabilityResult.Ok<List<FoldRange>>) result).value());
        }
        assertTrue(Files.readString(traceFile).contains("textDocument/foldingRange\n"));
    }

    @Test
    void aServerThatDoesNotAdvertiseFoldingIsNotAsked() throws Exception {
        Path file = Files.writeString(workspace.resolve("Demo.java"), "class Demo {}");
        Path traceFile = trace("unadvertised");
        List<String> command = fakeCommand(traceFile);
        command.add("--no-folding-range");
        try (LspClient client = new LspClient(config(command))) {
            CapabilityResult<List<FoldRange>> result = new LspNavigationProvider(client)
                    .foldingRanges(file, "class Demo {}");

            assertEquals("not-advertised", result.failureOf().orElseThrow().reason());
        }
        assertFalse(Files.readString(traceFile).contains("textDocument/foldingRange"));
    }

    private Path trace(String name) throws IOException {
        Path trace = workspace.resolve(name + ".trace");
        Files.writeString(trace, "");
        return trace;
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
}
