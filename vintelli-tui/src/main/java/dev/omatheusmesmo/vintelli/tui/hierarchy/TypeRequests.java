package dev.omatheusmesmo.vintelli.tui.hierarchy;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.TypeSite;

import java.util.List;
import java.util.function.Consumer;

/**
 * Answers the type hierarchy levels from the type hierarchy capability of the registry. Each request runs on a virtual
 * thread, and the answer goes to the render thread through {@code deliver}.
 */
public final class TypeRequests implements TypeFetch {

    private final CapabilityRegistry registry;
    private final Consumer<Runnable> deliver;

    /**
     * @param deliver hands an update to the render thread, which applies it on its next pass
     */
    public TypeRequests(CapabilityRegistry registry, Consumer<Runnable> deliver) {
        this.registry = registry;
        this.deliver = deliver;
    }

    @Override
    public void fetch(SourcePosition position, TypeTree.Direction direction,
            Consumer<CapabilityResult<List<TypeSite>>> answer) {
        Thread.ofVirtual().name("vintelli-type-hierarchy").start(() -> {
            CapabilityResult<List<TypeSite>> result = query(position, direction);
            deliver.accept(() -> answer.accept(result));
        });
    }

    private CapabilityResult<List<TypeSite>> query(SourcePosition position, TypeTree.Direction direction) {
        try {
            if (registry == null) {
                return CapabilityResult.failed(new CapabilityFailure("unavailable",
                        "capability registry is not configured"));
            }
            return switch (registry.typeHierarchy()) {
                case CapabilitySelection.Unavailable<TypeHierarchyCapability> unavailable ->
                        CapabilityResult.failed(new CapabilityFailure("unavailable", unavailable.reason()));
                case CapabilitySelection.Selected<TypeHierarchyCapability> selected ->
                        direction == TypeTree.Direction.SUPERTYPES
                                ? selected.provider().supertypes(position)
                                : selected.provider().subtypes(position);
            };
        } catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            return CapabilityResult.failed(new CapabilityFailure("failed", reason));
        }
    }
}
