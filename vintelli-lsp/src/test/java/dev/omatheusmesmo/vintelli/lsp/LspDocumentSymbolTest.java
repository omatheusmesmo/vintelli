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

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;

/**
 * What the client advertises decides what jdt.ls answers: a nested outline, and declarations inside the JDK. The
 * fake server follows the same rules, so it only nests and only names library classes for a client that asks.
 */
class LspDocumentSymbolTest {

    @TempDir
    Path workspace;

    @Test
    void theOutlineIsNestedBecauseTheClientAdvertisesHierarchicalSymbols() throws Exception {
        Path trace = workspace.resolve("outline.trace");
        try (LspClient client = client(trace, Optional.empty())) {
            List<NavigationCapability.DocumentSymbol> outline = ok(
                    new LspNavigationProvider(client).documentSymbols(document()));

            assertEquals(List.of("FakeClass"), outline.stream().map(NavigationCapability.DocumentSymbol::name)
                    .toList());
            assertEquals(List.of("fakeMethod"), outline.getFirst().children().stream()
                    .map(NavigationCapability.DocumentSymbol::name).toList());
        }
        assertTrue(Files.readString(trace).contains("hierarchicalDocumentSymbolSupport true\n"));
    }

    @Test
    void classFileSupportIsAddedToTheConfiguredInitializationOptions() throws Exception {
        Path trace = workspace.resolve("options.trace");
        try (LspClient client = client(trace, Optional.of("{\"note\":\"kept\"}"))) {
            ok(client.documentSymbols(document()));
        }
        assertTrue(Files.readString(trace).contains("initializationOptions "
                + "{\"note\":\"kept\",\"extendedClientCapabilities\":{\"classFileContentsSupport\":true}}\n"),
                Files.readString(trace));
    }

    @Test
    void aConfiguredClassFileSupportValueWins() throws Exception {
        Path trace = workspace.resolve("off.trace");
        String off = "{\"extendedClientCapabilities\":{\"classFileContentsSupport\":false}}";
        try (LspClient client = client(trace, Optional.of(off))) {
            ok(client.documentSymbols(document()));
        }
        assertTrue(Files.readString(trace).contains("initializationOptions " + off + "\n"), Files.readString(trace));
    }

    @Test
    void librarySupertypesReachTheGutterButNotTheHierarchyWindows() throws Exception {
        Path file = document();
        try (LspClient client = client(workspace.resolve("library.trace"), Optional.empty())) {
            List<NavigationCapability.Location> gutter = ok(new LspNavigationProvider(client)
                    .superTypes(new NavigationCapability.SourcePosition(file, 0, 6)));
            assertEquals(List.of("", FakeLspServer.LIBRARY_TYPE_URI),
                    gutter.stream().map(NavigationCapability.Location::externalUri).toList());

            List<TypeHierarchyCapability.TypeSite> types = ok(
                    client.supertypes(new TypeHierarchyCapability.SourcePosition(file, 0, 6)));
            assertEquals(List.of("fakeSuperType"), types.stream().map(TypeHierarchyCapability.TypeSite::symbol)
                    .toList());

            List<CallHierarchyCapability.CallSite> callees = ok(
                    client.callees(new CallHierarchyCapability.SourcePosition(file, 0, 0)));
            assertEquals(List.of("fakeCallee"), callees.stream().map(CallHierarchyCapability.CallSite::symbol)
                    .toList());
        }
    }

    @Test
    void workspaceSymbolsWithoutAFileComeAfterTheProjectOnes() throws Exception {
        try (LspClient client = client(workspace.resolve("symbols.trace"), Optional.empty())) {
            List<WorkspaceSymbolEntry> found = ok(client.workspaceSymbols(FakeLspServer.WORKSPACE_SYMBOL_QUERY));

            assertEquals(List.of("AbstractController", "abcoRun", "AbstractList", "ArrayList"),
                    found.stream().map(WorkspaceSymbolEntry::name).toList());
        }
    }

    private Path document() throws IOException {
        return Files.writeString(workspace.resolve("Fake.java"), "class Fake {}\n");
    }

    private LspClient client(Path trace, Optional<String> initializationOptions) throws URISyntaxException {
        List<String> command = new ArrayList<>(List.of(
                ProcessHandle.current().info().command().orElse("java"),
                "-cp", FakeLspServer.classpath(), FakeLspServer.class.getName(),
                "--trace", trace.toAbsolutePath().toString(), "--marker", "symbols", "--library-results"));
        LspProfileConfig.Profile profile = new StaticProfileConfig.StaticProfile(command,
                Optional.of(workspace.toString()), initializationOptions);
        return new LspClient(new StaticProfileConfig.StaticConfig(Optional.empty(), Map.of("unit", profile)));
    }

    private static <T> T ok(CapabilityResult<T> result) {
        if (result instanceof CapabilityResult.Ok<T> found) {
            return found.value();
        }
        throw new AssertionError(result.toString());
    }
}
