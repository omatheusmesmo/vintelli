package dev.omatheusmesmo.vintelli.api.capability;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Resolves the supertypes and subtypes of the type at a code position, served by the generic LSP client through the
 * {@code typeHierarchy/*} requests, or by an optional provider otherwise. The request carries a position, not a bare
 * name, the same way {@link CallHierarchyCapability} resolves its symbol.
 */
public interface TypeHierarchyCapability extends ProviderDescriptor {

    /**
     * @param position position of the type to resolve
     * @return the types the type under the position extends or implements, or a failed result when the position
     *         carries no resolvable type or the language services cannot answer yet
     */
    CapabilityResult<List<TypeSite>> supertypes(SourcePosition position);

    /**
     * @param position position of the type to resolve
     * @return the types that extend or implement the type under the position, or a failed result when the position
     *         carries no resolvable type or the language services cannot answer yet
     */
    CapabilityResult<List<TypeSite>> subtypes(SourcePosition position);

    record SourcePosition(Path filePath, int line, int column) {

        public SourcePosition {
            Objects.requireNonNull(filePath, "filePath");
        }
    }

    /**
     * @param container the enclosing package or scope the server names for the type, empty when it names none
     */
    record TypeSite(String symbol, String container, SourcePosition position) {

        public TypeSite {
            if (symbol == null || symbol.isBlank()) {
                throw new IllegalArgumentException("A type site always names its symbol");
            }
            container = container == null ? "" : container;
            Objects.requireNonNull(position, "position");
        }
    }
}
