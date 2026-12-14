package dev.omatheusmesmo.vintelli.tui.hierarchy;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.TypeSite;

import java.util.List;
import java.util.function.Consumer;

/**
 * Asks for one level of a type hierarchy. The answer is handed to {@code answer} on the render thread, so the window
 * never waits for the language server.
 */
@FunctionalInterface
public interface TypeFetch {

    void fetch(SourcePosition position, TypeTree.Direction direction,
            Consumer<CapabilityResult<List<TypeSite>>> answer);
}
