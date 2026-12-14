package dev.omatheusmesmo.vintelli.tui.editor;

import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityRegistry;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilitySelection;
import dev.omatheusmesmo.vintelli.api.capability.HoverCapability;
import dev.omatheusmesmo.vintelli.api.capability.HoverCapability.Documentation;

/**
 * The hover request of the editor: asks the registered hover provider for the documentation at a document position
 * and reads the answer into rows of text. The quick documentation popup and the Ctrl+hover link both use it, so they
 * see the same answers and the same failures. Failures come back as failed results, never as exceptions.
 */
final class HoverRequest {

    private HoverRequest() {
    }

    static CapabilityResult<List<HoverText.Row>> rows(CapabilityRegistry registry, CompletionSite site) {
        try {
            if (registry == null) {
                return CapabilityResult.failed(new CapabilityFailure("unavailable",
                        "capability registry is not configured"));
            }
            CapabilitySelection<HoverCapability> chosen = registry.hover();
            return switch (chosen) {
                case CapabilitySelection.Unavailable<HoverCapability> unavailable ->
                        CapabilityResult.failed(new CapabilityFailure("unavailable", unavailable.reason()));
                case CapabilitySelection.Selected<HoverCapability> selected ->
                        documentationOf(selected.provider().hover(site.file(), site.text(), site.row(), site.column()));
            };
        } catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            return CapabilityResult.failed(new CapabilityFailure("failed", reason));
        }
    }

    private static CapabilityResult<List<HoverText.Row>> documentationOf(CapabilityResult<Documentation> result) {
        if (result instanceof CapabilityResult.Ok<Documentation> ok) {
            return CapabilityResult.ok(HoverText.parse(ok.value().text()));
        }
        return CapabilityResult.failed(result.failureOf().orElseThrow());
    }
}
