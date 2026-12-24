package dev.omatheusmesmo.vintelli.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.Location;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.MethodSignature;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.SourcePosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The requests behind the gutter navigation markers, against a real fake server process. */
class LspGutterNavigationTest {

    @TempDir
    Path workspace;

    @Test
    void implementationsReturnEveryLocationTheServerSends() throws Exception {
        Path trace = workspace.resolve("implementations.log");
        Path file = Files.writeString(workspace.resolve("Fake.java"), "class Fake {}\n");
        try (LspClient client = client(trace)) {
            List<Location> found = ok(new LspNavigationProvider(client)
                    .implementations(new SourcePosition(file, 1, 9)));

            assertEquals(List.of(4, 6), found.stream().map(Location::line).toList());
        }
        assertTrue(Files.readString(trace).contains("implementation\n"));
    }

    @Test
    void theSuperMethodIsTheOneWithTheSameSignatureInASupertype() throws Exception {
        Path trace = workspace.resolve("supers.log");
        Path file = Files.writeString(workspace.resolve("Fake.java"), "class Fake {}\n");
        try (LspClient client = client(trace)) {
            LspNavigationProvider provider = new LspNavigationProvider(client);

            List<Location> found = ok(provider.superMethods(new SourcePosition(file, 0, 6),
                    MethodSignature.of("fakeMethod() : void")));
            List<Location> otherArity = ok(provider.superMethods(new SourcePosition(file, 0, 6),
                    MethodSignature.of("fakeMethod(String)")));

            assertEquals(1, found.size());
            assertEquals("SuperType.java", found.getFirst().filePath().getFileName().toString());
            assertEquals(5, found.getFirst().line());
            assertTrue(otherArity.isEmpty(), otherArity.toString());
        }
        assertTrue(Files.readString(trace).contains("typeHierarchy/supertypes\n"));
    }

    @Test
    void theDirectSupertypesAreReturnedAsDeclarationLocations() throws Exception {
        Path file = Files.writeString(workspace.resolve("Fake.java"), "class Fake {}\n");
        try (LspClient client = client(workspace.resolve("types.log"))) {
            List<Location> found = ok(new LspNavigationProvider(client).superTypes(new SourcePosition(file, 0, 6)));

            assertEquals(List.of(1), found.stream().map(Location::line).toList());
        }
    }

    @Test
    void aSignatureCountsOnlyTopLevelCommas() {
        assertEquals(new MethodSignature("put", 2), MethodSignature.of("put(Map<String, Integer>, int) : void"));
        assertEquals(new MethodSignature("run", 0), MethodSignature.of("run()"));
        assertEquals(new MethodSignature("run", 0), MethodSignature.of("run"));
    }

    private LspClient client(Path traceFile) throws URISyntaxException {
        List<String> command = new ArrayList<>(List.of(
                ProcessHandle.current().info().command().orElse("java"),
                "-cp", FakeLspServer.classpath(), FakeLspServer.class.getName(),
                "--trace", traceFile.toAbsolutePath().toString(), "--marker", "gutter"));
        LspProfileConfig.Profile profile = new StaticProfileConfig.StaticProfile(command,
                Optional.of(workspace.toString()), Optional.empty());
        return new LspClient(new StaticProfileConfig.StaticConfig(Optional.empty(), Map.of("unit", profile)));
    }

    private static <T> T ok(CapabilityResult<T> result) {
        if (result instanceof CapabilityResult.Ok<T> found) {
            return found.value();
        }
        throw new AssertionError(result.toString());
    }
}
