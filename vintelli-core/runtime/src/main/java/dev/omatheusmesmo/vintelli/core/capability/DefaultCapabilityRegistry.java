package dev.omatheusmesmo.vintelli.core.capability;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CodeActionCapability;
import dev.omatheusmesmo.vintelli.api.capability.CompletionCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.HoverCapability;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityStatus;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.DiagnosticsCapability;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.capability.ProviderDescriptor;
import dev.omatheusmesmo.vintelli.api.capability.ReadFileCapability;
import dev.omatheusmesmo.vintelli.api.capability.RenameCapability;
import dev.omatheusmesmo.vintelli.api.capability.RunCapability;
import dev.omatheusmesmo.vintelli.api.capability.SkippedProvider;
import dev.omatheusmesmo.vintelli.api.capability.TerminalCapability;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.api.statusbar.CapabilityStatusWidgets;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * Implementation of the read only capability contract. Holds the providers
 * registered for each capability, hands the ports out and feeds the status
 * read model. All state is final and immutable after construction: selection
 * reads provider health live, and thread visibility of a health flip is the
 * provider's job. Providers must be {@code @Singleton}: a dependent scoped
 * provider instantiated during discovery would never be destroyed.
 */
@Singleton
public final class DefaultCapabilityRegistry implements CapabilityRegistry {

    private final CapabilityOrders orders;
    private final ProviderGroup<RunCapability> runGroup;
    private final ProviderGroup<TerminalCapability> terminalGroup;
    private final ProviderGroup<ReadFileCapability> readGroup;
    private final ProviderGroup<DiagnosticsCapability> diagnosticsGroup;
    private final ProviderGroup<CallHierarchyCapability> callHierarchyGroup;
    private final ProviderGroup<TypeHierarchyCapability> typeHierarchyGroup;
    private final ProviderGroup<CodeActionCapability> codeActionGroup;
    private final ProviderGroup<CompletionCapability> completionGroup;
    private final ProviderGroup<HoverCapability> hoverGroup;
    private final ProviderGroup<RenameCapability> renameGroup;
    private final ProviderGroup<DebugCapability> debugGroup;
    private final ProviderGroup<EditorBridge> editorBridgeGroup;
    private final ProviderGroup<VersionControlCapability> versionControlGroup;

    @Inject
    DefaultCapabilityRegistry(Instance<RunCapability> runProviders, Instance<TerminalCapability> terminalProviders,
            Instance<ReadFileCapability> readFileProviders, Instance<DiagnosticsCapability> diagnosticsProviders,
            Instance<CallHierarchyCapability> callHierarchyProviders, Instance<EditorBridge> editorBridgeProviders,
            Instance<VersionControlCapability> versionControlProviders,
            Instance<CodeActionCapability> codeActionProviders, Instance<DebugCapability> debugProviders,
            Instance<CompletionCapability> completionProviders, Instance<HoverCapability> hoverProviders,
            Instance<RenameCapability> renameProviders, Instance<TypeHierarchyCapability> typeHierarchyProviders,
            CapabilityOrders orders) {
        this(collect(runProviders), collect(terminalProviders), collect(readFileProviders),
                collect(diagnosticsProviders), collect(callHierarchyProviders), collect(editorBridgeProviders),
                collect(versionControlProviders), collect(codeActionProviders), collect(debugProviders),
                collect(completionProviders), collect(hoverProviders), collect(renameProviders),
                collect(typeHierarchyProviders), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, CapabilityOrders orders) {
        this(runProviders, terminalProviders, readFileProviders, diagnosticsProviders, callHierarchyProviders,
                editorBridgeProviders, versionControlProviders, List.of(), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, List<CodeActionCapability> codeActionProviders,
            CapabilityOrders orders) {
        this(runProviders, terminalProviders, readFileProviders, diagnosticsProviders, callHierarchyProviders,
                editorBridgeProviders, versionControlProviders, codeActionProviders, List.of(), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, List<CodeActionCapability> codeActionProviders,
            List<DebugCapability> debugProviders, CapabilityOrders orders) {
        this(runProviders, terminalProviders, readFileProviders, diagnosticsProviders, callHierarchyProviders,
                editorBridgeProviders, versionControlProviders, codeActionProviders, debugProviders, List.of(), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, List<CodeActionCapability> codeActionProviders,
            List<DebugCapability> debugProviders, List<CompletionCapability> completionProviders,
            CapabilityOrders orders) {
        this(runProviders, terminalProviders, readFileProviders, diagnosticsProviders, callHierarchyProviders,
                editorBridgeProviders, versionControlProviders, codeActionProviders, debugProviders,
                completionProviders, List.of(), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, List<CodeActionCapability> codeActionProviders,
            List<DebugCapability> debugProviders, List<CompletionCapability> completionProviders,
            List<HoverCapability> hoverProviders, CapabilityOrders orders) {
        this(runProviders, terminalProviders, readFileProviders, diagnosticsProviders, callHierarchyProviders,
                editorBridgeProviders, versionControlProviders, codeActionProviders, debugProviders,
                completionProviders, hoverProviders, List.of(), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, List<CodeActionCapability> codeActionProviders,
            List<DebugCapability> debugProviders, List<CompletionCapability> completionProviders,
            List<HoverCapability> hoverProviders, List<RenameCapability> renameProviders, CapabilityOrders orders) {
        this(runProviders, terminalProviders, readFileProviders, diagnosticsProviders, callHierarchyProviders,
                editorBridgeProviders, versionControlProviders, codeActionProviders, debugProviders,
                completionProviders, hoverProviders, renameProviders, List.of(), orders);
    }

    DefaultCapabilityRegistry(List<RunCapability> runProviders, List<TerminalCapability> terminalProviders,
            List<ReadFileCapability> readFileProviders, List<DiagnosticsCapability> diagnosticsProviders,
            List<CallHierarchyCapability> callHierarchyProviders, List<EditorBridge> editorBridgeProviders,
            List<VersionControlCapability> versionControlProviders, List<CodeActionCapability> codeActionProviders,
            List<DebugCapability> debugProviders, List<CompletionCapability> completionProviders,
            List<HoverCapability> hoverProviders, List<RenameCapability> renameProviders,
            List<TypeHierarchyCapability> typeHierarchyProviders, CapabilityOrders orders) {
        this.orders = orders;
        this.runGroup = ProviderGroup.of(CapabilityType.RUN, runProviders);
        this.terminalGroup = ProviderGroup.of(CapabilityType.TERMINAL, terminalProviders);
        this.readGroup = ProviderGroup.of(CapabilityType.READ_FILE, readFileProviders);
        this.diagnosticsGroup = ProviderGroup.of(CapabilityType.DIAGNOSTICS, diagnosticsProviders);
        this.callHierarchyGroup = ProviderGroup.of(CapabilityType.CALL_HIERARCHY, callHierarchyProviders);
        this.editorBridgeGroup = ProviderGroup.of(CapabilityType.EDITOR_BRIDGE, editorBridgeProviders);
        this.versionControlGroup = ProviderGroup.of(CapabilityType.VERSION_CONTROL, versionControlProviders);
        this.codeActionGroup = ProviderGroup.of(CapabilityType.CODE_ACTION, codeActionProviders);
        this.debugGroup = ProviderGroup.of(CapabilityType.DEBUG, debugProviders);
        this.completionGroup = ProviderGroup.of(CapabilityType.COMPLETION, completionProviders);
        this.hoverGroup = ProviderGroup.of(CapabilityType.HOVER, hoverProviders);
        this.renameGroup = ProviderGroup.of(CapabilityType.RENAME, renameProviders);
        this.typeHierarchyGroup = ProviderGroup.of(CapabilityType.TYPE_HIERARCHY, typeHierarchyProviders);
    }

    @Override
    public CapabilitySelection<RunCapability> run() {
        return select(runGroup);
    }

    @Override
    public CapabilitySelection<TerminalCapability> terminal() {
        return select(terminalGroup);
    }

    @Override
    public CapabilitySelection<ReadFileCapability> readFile() {
        return select(readGroup);
    }

    @Override
    public CapabilitySelection<DiagnosticsCapability> diagnostics() {
        return select(diagnosticsGroup);
    }

    @Override
    public CapabilitySelection<CallHierarchyCapability> callHierarchy() {
        return select(callHierarchyGroup);
    }

    @Override
    public CapabilitySelection<TypeHierarchyCapability> typeHierarchy() {
        return select(typeHierarchyGroup);
    }

    @Override
    public CapabilitySelection<CodeActionCapability> codeActions() {
        return select(codeActionGroup);
    }

    @Override
    public CapabilitySelection<CompletionCapability> completion() {
        return select(completionGroup);
    }

    @Override
    public CapabilitySelection<HoverCapability> hover() {
        return select(hoverGroup);
    }

    @Override
    public CapabilitySelection<RenameCapability> rename() {
        return select(renameGroup);
    }

    @Override
    public CapabilitySelection<DebugCapability> debug() {
        return select(debugGroup);
    }

    @Override
    public CapabilitySelection<EditorBridge> editorBridge() {
        return select(editorBridgeGroup);
    }

    @Override
    public CapabilitySelection<VersionControlCapability> versionControl() {
        return select(versionControlGroup);
    }

    @Override
    public List<CapabilityStatus> snapshot() {
        List<CapabilityStatus> rows = new ArrayList<>();
        rows.add(status(runGroup));
        rows.add(status(terminalGroup));
        rows.add(status(readGroup));
        rows.add(status(diagnosticsGroup));
        rows.add(status(callHierarchyGroup));
        rows.add(status(editorBridgeGroup));
        rows.add(status(versionControlGroup));
        rows.add(status(codeActionGroup));
        rows.add(status(debugGroup));
        rows.add(status(completionGroup));
        rows.add(status(hoverGroup));
        rows.add(status(renameGroup));
        rows.add(status(typeHierarchyGroup));
        return List.copyOf(rows);
    }

    @Override
    public List<CapabilityStatusWidgets> statusBarSnapshot() {
        return List.of(statusBarStatus(runGroup), statusBarStatus(terminalGroup), statusBarStatus(readGroup),
                statusBarStatus(diagnosticsGroup), statusBarStatus(callHierarchyGroup),
                statusBarStatus(editorBridgeGroup), statusBarStatus(versionControlGroup),
                statusBarStatus(codeActionGroup), statusBarStatus(debugGroup), statusBarStatus(completionGroup),
                statusBarStatus(hoverGroup), statusBarStatus(renameGroup), statusBarStatus(typeHierarchyGroup));
    }

    private <T extends ProviderDescriptor> CapabilityStatus status(ProviderGroup<T> group) {
        ProviderChoice choice = CapabilitySelector.choose(group.capability(), group.snapshots(),
                orders.orderFor(group.capability()));
        if (!choice.isAvailable()) {
            return CapabilityStatus.unavailable(group.capability(), choice.unavailableReason());
        }
        List<SkippedProvider> skipped = new ArrayList<>(choice.skipped().size());
        for (ProviderSnapshot passed : choice.skipped()) {
            skipped.add(new SkippedProvider(passed.identifier(), passed.health().reason()));
        }
        return CapabilityStatus.available(group.capability(), choice.selected().identifier(),
                choice.selected().provenance(), skipped);
    }

    private <T extends ProviderDescriptor> CapabilityStatusWidgets statusBarStatus(ProviderGroup<T> group) {
        ProviderChoice choice = CapabilitySelector.choose(group.capability(), group.snapshots(),
                orders.orderFor(group.capability()));
        if (!choice.isAvailable()) {
            return new CapabilityStatusWidgets(CapabilityStatus.unavailable(group.capability(),
                    choice.unavailableReason()), List.of());
        }
        List<SkippedProvider> skipped = new ArrayList<>(choice.skipped().size());
        for (ProviderSnapshot passed : choice.skipped()) {
            skipped.add(new SkippedProvider(passed.identifier(), passed.health().reason()));
        }
        T provider = group.provider(choice.selected().identifier());
        CapabilityStatus status = CapabilityStatus.available(group.capability(), choice.selected().identifier(),
                choice.selected().provenance(), skipped);
        return new CapabilityStatusWidgets(status, provider.statusBarWidgets(group.capability()));
    }

    private <T extends ProviderDescriptor> CapabilitySelection<T> select(ProviderGroup<T> group) {
        ProviderChoice choice = CapabilitySelector.choose(group.capability(), group.snapshots(),
                orders.orderFor(group.capability()));
        if (!choice.isAvailable()) {
            return CapabilitySelection.unavailable(group.capability(), choice.unavailableReason());
        }
        return CapabilitySelection.selected(group.capability(), group.provider(choice.selected().identifier()));
    }

    private static <T> List<T> collect(Instance<T> providers) {
        List<T> collected = new ArrayList<>();
        for (T provider : providers) {
            collected.add(provider);
        }
        return List.copyOf(collected);
    }

    private static final class ProviderGroup<T extends ProviderDescriptor> {

        private final CapabilityType capability;
        private final List<T> ports;
        private final List<String> identifiers;
        private final Map<String, T> byIdentifier;

        private static <T extends ProviderDescriptor> ProviderGroup<T> of(CapabilityType capability, List<T> ports) {
            Map<String, T> byIdentifier = new LinkedHashMap<>();
            List<String> identifiers = new ArrayList<>(ports.size());
            for (T port : ports) {
                String identifier = reportedIdentifierOf(port, capability);
                T previous = byIdentifier.putIfAbsent(identifier, port);
                if (previous != null) {
                    throw new IllegalStateException("Two providers of '" + capability.label()
                            + "' share the identifier '" + identifier + "'");
                }
                identifiers.add(identifier);
            }
            return new ProviderGroup<>(capability, List.copyOf(ports), List.copyOf(identifiers), Map.copyOf(byIdentifier));
        }

        private static <T extends ProviderDescriptor> String reportedIdentifierOf(T port, CapabilityType capability) {
            String identifier;
            try {
                identifier = port.identifier();
            } catch (RuntimeException failure) {
                throw new IllegalStateException("The provider " + port.getClass().getName() + " of '"
                        + capability.label() + "' failed while reporting its identifier: " + failure,
                        failure);
            }
            if (identifier == null || identifier.isBlank()) {
                throw new IllegalStateException("The provider " + port.getClass().getName() + " of '"
                        + capability.label() + "' must report a non blank identifier");
            }
            return identifier;
        }

        private ProviderGroup(CapabilityType capability, List<T> ports, List<String> identifiers,
                Map<String, T> byIdentifier) {
            this.capability = capability;
            this.ports = ports;
            this.identifiers = identifiers;
            this.byIdentifier = byIdentifier;
        }

        CapabilityType capability() {
            return capability;
        }

        List<ProviderSnapshot> snapshots() {
            List<ProviderSnapshot> snapshots = new ArrayList<>(ports.size());
            for (int index = 0; index < ports.size(); index++) {
                snapshots.add(ProviderSnapshot.of(identifiers.get(index), ports.get(index)));
            }
            return snapshots;
        }

        T provider(String identifier) {
            return byIdentifier.get(identifier);
        }
    }
}
