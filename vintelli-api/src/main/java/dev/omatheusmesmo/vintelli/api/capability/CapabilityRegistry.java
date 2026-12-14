package dev.omatheusmesmo.vintelli.api.capability;

import java.util.List;

import dev.omatheusmesmo.vintelli.api.statusbar.CapabilityStatusWidgets;

/**
 * Read only view of the capability selection that the app runs with. Tool
 * windows, the status bar and the CLI consume this interface only; the module
 * that wires real providers owns the implementation.
 *
 * <p>Every read recomputes the selection from live provider health, so a
 * provider flipping unhealthy is reflected on the next call without any
 * registration step. The snapshot reads each capability separately: it is not
 * an atomic view across capabilities.
 */
public interface CapabilityRegistry {

    /**
     * @return the current run provider, or an explicit unavailable state
     */
    CapabilitySelection<RunCapability> run();

    /**
     * @return the current terminal provider, or an explicit unavailable state
     */
    CapabilitySelection<TerminalCapability> terminal();

    /**
     * @return the current read-file provider, or an explicit unavailable state
     */
    CapabilitySelection<ReadFileCapability> readFile();

    /**
     * @return the current diagnostics provider, or an explicit unavailable state
     */
    CapabilitySelection<DiagnosticsCapability> diagnostics();

    /**
     * @return the current call-hierarchy provider, or an explicit unavailable state
     */
    CapabilitySelection<CallHierarchyCapability> callHierarchy();

    /**
     * @return the current type-hierarchy provider, or an explicit unavailable state
     */
    default CapabilitySelection<TypeHierarchyCapability> typeHierarchy() {
        return CapabilitySelection.unavailable(CapabilityType.TYPE_HIERARCHY, "No type hierarchy provider is installed");
    }

    /**
     * @return the current code action provider, or an explicit unavailable state
     */
    CapabilitySelection<CodeActionCapability> codeActions();

    /**
     * @return the current code completion provider, or an explicit unavailable state
     */
    default CapabilitySelection<CompletionCapability> completion() {
        return CapabilitySelection.unavailable(CapabilityType.COMPLETION, "No completion provider is installed");
    }

    /**
     * @return the current documentation provider, or an explicit unavailable state
     */
    default CapabilitySelection<HoverCapability> hover() {
        return CapabilitySelection.unavailable(CapabilityType.HOVER, "No hover provider is installed");
    }

    /**
     * @return the current rename provider, or an explicit unavailable state
     */
    default CapabilitySelection<RenameCapability> rename() {
        return CapabilitySelection.unavailable(CapabilityType.RENAME, "No rename provider is installed");
    }

    /**
     * @return the current debug provider, or an explicit unavailable state
     */
    default CapabilitySelection<DebugCapability> debug() {
        return CapabilitySelection.unavailable(CapabilityType.DEBUG, "No debug provider is installed");
    }

    /**
     * @return the current editor bridging provider, or an explicit unavailable state
     */
    CapabilitySelection<EditorBridge> editorBridge();

    /**
     * @return the current version control provider, or an explicit unavailable state
     */
    CapabilitySelection<VersionControlCapability> versionControl();

    /**
     * One status row per capability: the read model a status bar renders (for
     * example the provider identifier of {@link CapabilityType#DIAGNOSTICS} as
     * {@code Problems: jdtls}).
     */
    List<CapabilityStatus> snapshot();

    /**
     * Snapshot used only while rendering the TUI status bar. Unlike
     * {@link #snapshot()}, this may request provider widget contributions.
     * Implementations should keep such contributions quick and non-blocking.
     */
    default List<CapabilityStatusWidgets> statusBarSnapshot() {
        return snapshot().stream().map(status -> new CapabilityStatusWidgets(status, List.of())).toList();
    }
}
