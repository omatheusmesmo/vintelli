package dev.omatheusmesmo.vintelli.lsp;

import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * Provider of the {@link TypeHierarchyCapability} port backed by the generic LSP client through the
 * {@code typeHierarchy/*} requests. The identifier follows the active profile; supertypes and subtypes both resolve
 * from a document position, so no bare symbol handling is needed.
 */
@Singleton
public final class LspTypeHierarchyProvider implements TypeHierarchyCapability {

    private final LspClient client;

    @Inject
    LspTypeHierarchyProvider(LspClient client) {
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
    public CapabilityResult<List<TypeSite>> supertypes(SourcePosition position) {
        return client.supertypes(position);
    }

    @Override
    public CapabilityResult<List<TypeSite>> subtypes(SourcePosition position) {
        return client.subtypes(position);
    }
}
