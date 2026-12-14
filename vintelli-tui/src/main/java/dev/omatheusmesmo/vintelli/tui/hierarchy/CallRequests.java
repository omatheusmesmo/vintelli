package dev.omatheusmesmo.vintelli.tui.hierarchy;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.CallSite;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;

import java.util.List;
import java.util.function.Consumer;

/**
 * Answers the call hierarchy levels from the call hierarchy capability of the registry. Each request runs on a virtual
 * thread, and the answer goes to the render thread through {@code deliver}.
 */
public final class CallRequests implements CallFetch {

    private final CapabilityRegistry registry;
    private final Consumer<Runnable> deliver;

    /**
     * @param deliver hands an update to the render thread, which applies it on its next pass
     */
    public CallRequests(CapabilityRegistry registry, Consumer<Runnable> deliver) {
        this.registry = registry;
        this.deliver = deliver;
    }

    @Override
    public void fetch(SourcePosition position, CallTree.Direction direction,
            Consumer<CapabilityResult<List<CallSite>>> answer) {
        Thread.ofVirtual().name("vintelli-call-hierarchy").start(() -> {
            CapabilityResult<List<CallSite>> result = query(position, direction);
            deliver.accept(() -> answer.accept(result));
        });
    }

    private CapabilityResult<List<CallSite>> query(SourcePosition position, CallTree.Direction direction) {
        try {
            if (registry == null) {
                return CapabilityResult.failed(new CapabilityFailure("unavailable",
                        "capability registry is not configured"));
            }
            return switch (registry.callHierarchy()) {
                case CapabilitySelection.Unavailable<CallHierarchyCapability> unavailable ->
                        CapabilityResult.failed(new CapabilityFailure("unavailable", unavailable.reason()));
                case CapabilitySelection.Selected<CallHierarchyCapability> selected ->
                        direction == CallTree.Direction.INCOMING
                                ? selected.provider().callers(position)
                                : selected.provider().callees(position);
            };
        } catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            return CapabilityResult.failed(new CapabilityFailure("failed", reason));
        }
    }
}
