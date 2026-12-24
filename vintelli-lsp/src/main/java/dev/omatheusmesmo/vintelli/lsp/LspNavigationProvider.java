package dev.omatheusmesmo.vintelli.lsp;

import java.nio.file.Path;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/** Navigation provider backed by the configured language server over stdio. */
@Singleton
public final class LspNavigationProvider implements NavigationCapability, FoldingCapability {

    private final LspClient client;

    @Inject
    LspNavigationProvider(LspClient client) {
        this.client = client;
    }

    @Override
    public ProviderHealth health() {
        return client.health();
    }

    @Override
    public String identifier() {
        return client.activeProfileName().orElse("lsp");
    }

    @Override
    public String provenance() {
        return client.activeProvenance();
    }

    @Override
    public CapabilityResult<List<Location>> definition(SourcePosition position) {
        return map(client.definition(position.filePath(), position.line(), position.column()));
    }

    @Override
    public CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration) {
        return map(client.references(position.filePath(), position.line(), position.column(), includeDeclaration));
    }

    @Override
    public CapabilityResult<List<Location>> implementations(SourcePosition position) {
        return map(client.implementations(position.filePath(), position.line(), position.column()));
    }

    @Override
    public CapabilityResult<List<Location>> superTypes(SourcePosition position) {
        return map(client.superTypes(position.filePath(), position.line(), position.column()));
    }

    @Override
    public CapabilityResult<List<Location>> superMethods(SourcePosition type, MethodSignature method) {
        return map(client.superMethods(type.filePath(), type.line(), type.column(), method));
    }

    @Override
    public CapabilityResult<String> externalSource(Location location) {
        return client.classFileContents(location.externalUri());
    }

    @Override
    public CapabilityResult<List<DocumentHighlight>> documentHighlights(SourcePosition position) {
        CapabilityResult<List<DocumentHighlightEntry>> result = client.documentHighlights(position.filePath(),
                position.line(), position.column());
        if (result instanceof CapabilityResult.Ok<List<DocumentHighlightEntry>> ok) {
            return CapabilityResult.ok(ok.value().stream().map(LspNavigationProvider::map).toList());
        }
        CapabilityResult.Failed<List<DocumentHighlightEntry>> failed =
                (CapabilityResult.Failed<List<DocumentHighlightEntry>>) result;
        return CapabilityResult.failed(failed.failure());
    }

    @Override
    public CapabilityResult<List<CodeActionCapability.SourceRange>> selectionRanges(SourcePosition position) {
        CapabilityResult<List<SelectionRangeEntry>> result = client.selectionRanges(position.filePath(),
                position.line(), position.column());
        if (result instanceof CapabilityResult.Ok<List<SelectionRangeEntry>> ok) {
            return CapabilityResult.ok(ok.value().stream().map(LspNavigationProvider::rangeOf).toList());
        }
        CapabilityResult.Failed<List<SelectionRangeEntry>> failed =
                (CapabilityResult.Failed<List<SelectionRangeEntry>>) result;
        return CapabilityResult.failed(failed.failure());
    }

    @Override
    public CapabilityResult<List<FoldingCapability.FoldRange>> foldingRanges(Path file, String content) {
        return client.foldingRanges(file, content);
    }

    @Override
    public CapabilityResult<List<NavigationCapability.DocumentSymbol>> documentSymbols(Path file) {
        CapabilityResult<List<dev.omatheusmesmo.vintelli.lsp.DocumentSymbol>> result = client.documentSymbols(file);
        if (result instanceof CapabilityResult.Ok<List<dev.omatheusmesmo.vintelli.lsp.DocumentSymbol>> ok) {
            return CapabilityResult.ok(ok.value().stream().map(LspNavigationProvider::map).toList());
        }
        CapabilityResult.Failed<List<dev.omatheusmesmo.vintelli.lsp.DocumentSymbol>> failed =
                (CapabilityResult.Failed<List<dev.omatheusmesmo.vintelli.lsp.DocumentSymbol>>) result;
        return CapabilityResult.failed(failed.failure());
    }

    @Override
    public CapabilityResult<List<NavigationCapability.WorkspaceSymbol>> workspaceSymbols(String query) {
        CapabilityResult<List<WorkspaceSymbolEntry>> result = client.workspaceSymbols(query);
        if (result instanceof CapabilityResult.Ok<List<WorkspaceSymbolEntry>> ok) {
            return CapabilityResult.ok(ok.value().stream().map(LspNavigationProvider::map).toList());
        }
        CapabilityResult.Failed<List<WorkspaceSymbolEntry>> failed =
                (CapabilityResult.Failed<List<WorkspaceSymbolEntry>>) result;
        return CapabilityResult.failed(failed.failure());
    }

    private static DocumentHighlight map(DocumentHighlightEntry highlight) {
        DocumentHighlight.Kind kind = switch (highlight.kind()) {
            case 2 -> DocumentHighlight.Kind.READ;
            case 3 -> DocumentHighlight.Kind.WRITE;
            default -> DocumentHighlight.Kind.TEXT;
        };
        return new DocumentHighlight(new CodeActionCapability.SourceRange(highlight.startLine(),
                highlight.startColumn(), highlight.endLine(), highlight.endColumn()), kind);
    }

    private static CodeActionCapability.SourceRange rangeOf(SelectionRangeEntry range) {
        return new CodeActionCapability.SourceRange(range.startLine(), range.startColumn(), range.endLine(),
                range.endColumn());
    }

    private static NavigationCapability.WorkspaceSymbol map(WorkspaceSymbolEntry symbol) {
        return new NavigationCapability.WorkspaceSymbol(symbol.name(), symbol.kind(), symbol.container(),
                symbol.file().map(file -> new Location(file, symbol.line(), symbol.column())));
    }

    private static NavigationCapability.DocumentSymbol map(dev.omatheusmesmo.vintelli.lsp.DocumentSymbol symbol) {
        return new NavigationCapability.DocumentSymbol(symbol.name(), symbol.kind().getValue(), symbol.startLine(), symbol.startColumn(),
                symbol.endLine(), symbol.endColumn(), symbol.selectionStartLine(), symbol.selectionStartColumn(),
                symbol.selectionEndLine(), symbol.selectionEndColumn(),
                symbol.children().stream().map(LspNavigationProvider::map).toList(), symbol.detail());
    }

    private static Location locationOf(CodeReference reference) {
        String target = reference.targetFile();
        if (!target.startsWith("jdt:")) {
            return new Location(Path.of(target), reference.startLine(), reference.startColumn());
        }
        int query = target.indexOf('?');
        String resource = query < 0 ? target : target.substring(0, query);
        return new Location(Path.of(resource.substring(resource.lastIndexOf('/') + 1)), reference.startLine(),
                reference.startColumn(), target);
    }

    private static CapabilityResult<List<Location>> map(CapabilityResult<List<CodeReference>> result) {
        if (result instanceof CapabilityResult.Ok<List<CodeReference>> ok) {
            return CapabilityResult.ok(ok.value().stream()
                    .map(LspNavigationProvider::locationOf)
                    .toList());
        }
        CapabilityResult.Failed<List<CodeReference>> failed = (CapabilityResult.Failed<List<CodeReference>>) result;
        return CapabilityResult.failed(failed.failure());
    }
}
