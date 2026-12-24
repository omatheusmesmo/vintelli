package dev.omatheusmesmo.vintelli.api.capability;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Resolves symbol definitions and references from a document position. */
public interface NavigationCapability extends ProviderDescriptor {

    /** @return locations containing the definition of the symbol at {@code position} */
    CapabilityResult<List<Location>> definition(SourcePosition position);

    /** @return locations containing references to the symbol at {@code position} */
    CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration);

    /**
     * @return the text of a source that is not a file, for a location with an {@code externalUri}; the default fails
     *         with reason {@code not-supported}
     */
    default CapabilityResult<String> externalSource(Location location) {
        return CapabilityResult.failed(new CapabilityFailure("not-supported",
                "the provider cannot read a source that is not a file"));
    }

    /**
     * @return the document outline (classes, methods, fields, ...) the server
     *         returns for the file, or a failed result when the provider cannot
     *         answer
     */
    CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file);

    /**
     * Alias for {@link #documentSymbols(Path)} matching the LSP request name.
     */
    default CapabilityResult<List<DocumentSymbol>> documentSymbol(Path file) {
        return documentSymbols(file);
    }

    /**
     * Alias for {@link #documentSymbols(Path)}.
     */
    default CapabilityResult<List<DocumentSymbol>> symbols(Path file) {
        return documentSymbols(file);
    }

    /**
     * @return the symbols of the workspace that match the query, in the order the server ranks them, or a failed
     *         result when the provider cannot answer
     */
    CapabilityResult<List<WorkspaceSymbol>> workspaceSymbols(String query);

    /**
     * @return the occurrences of the symbol at {@code position} inside its own file, each with how it uses the
     *         symbol, or a failed result when the provider cannot answer; the default fails with reason
     *         {@code not-supported}, and a provider whose server does not offer the request fails with
     *         {@code not-advertised}
     */
    default CapabilityResult<List<DocumentHighlight>> documentHighlights(SourcePosition position) {
        return CapabilityResult.failed(new CapabilityFailure("not-supported",
                "the provider cannot highlight the usages of a symbol"));
    }

    /**
     * @return the ranges that enclose the position, innermost first, each one enclosing the previous, or a failed
     *         result when the provider cannot answer; the default fails with reason {@code not-supported}, and a
     *         provider whose server does not offer the request fails with {@code not-advertised}
     */
    default CapabilityResult<List<CodeActionCapability.SourceRange>> selectionRanges(SourcePosition position) {
        return CapabilityResult.failed(new CapabilityFailure("not-supported",
                "the provider cannot select the ranges that enclose a position"));
    }

    /** One occurrence of a symbol in the file, with the way the code uses it. */
    record DocumentHighlight(CodeActionCapability.SourceRange range, Kind kind) {
        public DocumentHighlight {
            Objects.requireNonNull(range, "range");
            Objects.requireNonNull(kind, "kind");
        }

        /** How an occurrence uses the symbol: plain text, a read of it or a write to it. */
        public enum Kind {
            TEXT, READ, WRITE
        }
    }

    /** A source document position, with zero based line and UTF-16 column. */
    record SourcePosition(Path filePath, int line, int column) {
        public SourcePosition {
            Objects.requireNonNull(filePath, "filePath");
        }
    }

    /**
     * A resolved file position, with zero based line and UTF-16 column. {@code externalUri} is the server URI of a
     * source that is not a file, such as a {@code jdt://} class of a library, and is empty for a file.
     */
    record Location(Path filePath, int line, int column, String externalUri) {
        public Location {
            Objects.requireNonNull(filePath, "filePath");
            Objects.requireNonNull(externalUri, "externalUri");
        }

        public Location(Path filePath, int line, int column) {
            this(filePath, line, column, "");
        }
    }

    /**
     * One symbol of the workspace. {@code kind} is the LSP symbol kind number, {@code container} the package or the
     * outer type, and {@code location} is empty when the symbol is not in a file the editor can open, such as a
     * library type.
     */
    record WorkspaceSymbol(String name, int kind, String container, Optional<Location> location) {
        public WorkspaceSymbol {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(container, "container");
            Objects.requireNonNull(location, "location");
        }
    }

    /** One node of a document outline; {@code detail} is the signature or type the server adds, empty when none. */
    record DocumentSymbol(String name, int kind, int startLine, int startColumn, int endLine, int endColumn,
            int selectionStartLine, int selectionStartColumn, int selectionEndLine, int selectionEndColumn,
            List<DocumentSymbol> children, String detail) {
        public DocumentSymbol {
            Objects.requireNonNull(name, "name");
            detail = detail == null ? "" : detail;
            if (children == null) {
                children = List.of();
            } else {
                children = List.copyOf(children);
            }
        }

        public DocumentSymbol(String name, int kind, int startLine, int startColumn, int endLine, int endColumn,
                int selectionStartLine, int selectionStartColumn, int selectionEndLine, int selectionEndColumn,
                List<DocumentSymbol> children) {
            this(name, kind, startLine, startColumn, endLine, endColumn, selectionStartLine, selectionStartColumn,
                    selectionEndLine, selectionEndColumn, children, "");
        }
    }
}
