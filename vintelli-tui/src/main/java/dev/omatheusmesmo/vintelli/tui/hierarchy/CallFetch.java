package dev.omatheusmesmo.vintelli.tui.hierarchy;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.CallSite;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;

import java.util.List;
import java.util.function.Consumer;

/**
 * Asks for one level of a call hierarchy. The answer is handed to {@code answer} on the render thread, so the window
 * never waits for the language server.
 */
@FunctionalInterface
public interface CallFetch {

    void fetch(SourcePosition position, CallTree.Direction direction,
            Consumer<CapabilityResult<List<CallSite>>> answer);
}
