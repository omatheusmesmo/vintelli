package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationContext;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationRequest;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DebugWatchesTest {

    @TempDir
    Path configRoot;

    @TempDir
    Path project;

    private DebugWatchStore store(Path root) {
        return new DebugWatchStore(configRoot, root);
    }

    @Test
    void nothingIsPlannedUntilTheProjectAllowedWatches() throws Exception {
        DebugWatches watches = new DebugWatches(store(project));
        watches.add("count + 1");

        assertTrue(watches.planFor(3, 7L).isEmpty(), "watches run code in the debuggee, so none is planned before consent");
        assertFalse(watches.enabled());
        assertThrows(IllegalStateException.class, () -> watches.setEnabled(true));

        watches.grantConsent();
        assertTrue(watches.planFor(3, 7L).isPresent());
    }

    @Test
    void eachRowIsEvaluatedInTheWatchContextAndAFailureStaysOnItsRow() throws Exception {
        DebugWatches watches = new DebugWatches(store(project));
        watches.add("answer");
        watches.add("missing value");
        watches.grantConsent();
        List<EvaluationRequest> requests = new ArrayList<>();

        List<DebugWatches.Evaluated> rows = watches.planFor(3, 7L).orElseThrow().run(request -> {
            requests.add(request);
            return request.expression().startsWith("missing")
                    ? CapabilityResult.failed(new CapabilityFailure("Cannot find symbol", ""))
                    : CapabilityResult.ok(new EvaluationResult("42", "int", false));
        });

        assertEquals(2, rows.size());
        assertTrue(rows.get(0).result() instanceof CapabilityResult.Ok<EvaluationResult> value
                && value.value().value().equals("42"));
        assertTrue(rows.get(1).result() instanceof CapabilityResult.Failed<EvaluationResult> failure
                && failure.failure().reason().equals("Cannot find symbol"));
        assertTrue(requests.stream().allMatch(request -> request.context() == EvaluationContext.WATCH
                && request.confirmed() && request.frameId() == 3 && request.expectedInspectionGeneration() == 7L));
    }

    @Test
    void aValueIsShownOnlyForTheStopItWasReadAt() throws Exception {
        DebugWatches watches = new DebugWatches(store(project));
        watches.add("answer");
        watches.grantConsent();
        List<DebugWatches.Evaluated> rows = watches.planFor(1, 7L).orElseThrow().run(
                request -> CapabilityResult.ok(new EvaluationResult("42", "int", false)));

        watches.remember(7L, rows);

        assertTrue(watches.resultAt(0, 7L).isPresent());
        assertTrue(watches.resultAt(0, 8L).isEmpty(), "a value from an earlier stop must never be shown as current");
        assertTrue(watches.resultAt(0, -1L).isEmpty(), "a stop that is not inspectable shows no value");
        watches.replace(0, "answer + 1");
        assertTrue(watches.resultAt(0, 7L).isEmpty(), "an edited watch has no value until it is evaluated again");
    }

    @Test
    void rejectsBlankMultiLineAndOversizedExpressionsAndCapsTheCount() throws Exception {
        DebugWatches watches = new DebugWatches(store(project));

        assertThrows(IllegalArgumentException.class, () -> watches.add("   "));
        assertThrows(IllegalArgumentException.class, () -> watches.add("a\nb"));
        assertThrows(IllegalArgumentException.class, () -> watches.add("x".repeat(EvaluationRequest.MAX_EXPRESSION_LENGTH + 1)));
        for (int index = 0; index < DebugWatches.MAX_WATCHES; index++) {
            watches.add("value" + index);
        }
        assertThrows(IllegalArgumentException.class, () -> watches.add("one more"));
        assertEquals(DebugWatches.MAX_WATCHES, watches.expressions().size());
    }

    @Test
    void watchesRoundTripThroughTheProjectStoreWithConsentAndDoNotLeakAcrossProjects() throws Exception {
        DebugWatches watches = new DebugWatches(store(project));
        watches.add("counter");
        watches.add("items.size()");
        watches.grantConsent();
        watches.remove(0);

        DebugWatches reopened = new DebugWatches(store(project));
        assertEquals(List.of("items.size()"), reopened.expressions());
        assertTrue(reopened.consented());
        assertTrue(reopened.enabled());

        Path otherProject = configRoot.resolve("other-project");
        assertEquals(List.of(), new DebugWatches(store(otherProject)).expressions(),
                "watches are stored per project");
    }

    @Test
    void unusableEntriesInTheStoreLoadAsNothingAndTheRestSurvives() throws Exception {
        store(project).save(new DebugWatchStore.State(List.of("valid", "x".repeat(1001), "  "), true, true));

        DebugWatches reopened = new DebugWatches(store(project));

        assertEquals(List.of("valid"), reopened.expressions());
        assertTrue(reopened.consented());
    }
}
