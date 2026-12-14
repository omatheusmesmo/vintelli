package dev.omatheusmesmo.vintelli.tui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationContext;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationRequest;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationResult;

/**
 * The watch expressions of one project and their values at one stop. A watch runs code in the debuggee, so a
 * batch is planned only after the user allowed watches for the project. The plan is an immutable copy that a
 * worker thread runs without touching the window state; the window reads results only for the stop they came from.
 */
final class DebugWatches {

    static final int MAX_WATCHES = 20;

    record Evaluated(String expression, CapabilityResult<EvaluationResult> result) {
    }

    record Batch(List<String> expressions, int frameId, long stop) {

        List<Evaluated> run(Function<EvaluationRequest, CapabilityResult<EvaluationResult>> evaluator) {
            List<Evaluated> rows = new ArrayList<>();
            for (String expression : expressions) {
                if (Thread.currentThread().isInterrupted()) {
                    break;
                }
                rows.add(new Evaluated(expression, evaluate(evaluator, expression)));
            }
            return List.copyOf(rows);
        }

        private CapabilityResult<EvaluationResult> evaluate(
                Function<EvaluationRequest, CapabilityResult<EvaluationResult>> evaluator, String expression) {
            try {
                return evaluator.apply(new EvaluationRequest(frameId, expression, stop, true, EvaluationContext.WATCH));
            } catch (RuntimeException failure) {
                return CapabilityResult.failed(new CapabilityFailure(
                        failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(), ""));
            }
        }
    }

    private final DebugWatchStore store;
    private List<String> expressions;
    private boolean consented;
    private boolean enabled;
    private List<Evaluated> results = List.of();
    private long resultsStop = -1;

    DebugWatches(DebugWatchStore store) {
        this.store = store;
        DebugWatchStore.State state = store.load();
        expressions = state.expressions();
        consented = state.consented();
        enabled = state.enabled();
    }

    List<String> expressions() {
        return expressions;
    }

    boolean enabled() {
        return enabled;
    }

    boolean consented() {
        return consented;
    }

    void add(String raw) throws IOException {
        if (expressions.size() >= MAX_WATCHES) {
            throw new IllegalArgumentException("A project keeps at most " + MAX_WATCHES + " watches");
        }
        List<String> updated = new ArrayList<>(expressions);
        updated.add(expressionOf(raw));
        expressions = List.copyOf(updated);
        clearResults();
        persist();
    }

    void replace(int index, String raw) throws IOException {
        List<String> updated = new ArrayList<>(expressions);
        updated.set(index, expressionOf(raw));
        expressions = List.copyOf(updated);
        clearResults();
        persist();
    }

    void remove(int index) throws IOException {
        List<String> updated = new ArrayList<>(expressions);
        updated.remove(index);
        expressions = List.copyOf(updated);
        clearResults();
        persist();
    }

    void grantConsent() throws IOException {
        consented = true;
        enabled = true;
        clearResults();
        persist();
    }

    void setEnabled(boolean value) throws IOException {
        if (value && !consented) {
            throw new IllegalStateException("Watches run only after the project allowed them");
        }
        enabled = value;
        clearResults();
        persist();
    }

    /** The batch to run at this stop, empty until the project allowed watches and while none is saved. */
    Optional<Batch> planFor(int frameId, long stop) {
        if (!enabled || !consented || expressions.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Batch(expressions, frameId, stop));
    }

    void remember(long stop, List<Evaluated> rows) {
        results = List.copyOf(rows);
        resultsStop = stop;
    }

    void clearResults() {
        results = List.of();
        resultsStop = -1;
    }

    Optional<CapabilityResult<EvaluationResult>> resultAt(int index, long stop) {
        if (resultsStop != stop || index < 0 || index >= results.size() || index >= expressions.size()
                || !results.get(index).expression().equals(expressions.get(index))) {
            return Optional.empty();
        }
        return Optional.of(results.get(index).result());
    }

    /** The expression as it is stored: stripped, one line, within the request limit. */
    static String expressionOf(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("A watch needs an expression");
        }
        return new EvaluationRequest(0, raw, 0L, true, EvaluationContext.WATCH).expression();
    }

    static Optional<String> checkedExpression(String raw) {
        try {
            return Optional.of(expressionOf(raw));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private void persist() throws IOException {
        store.save(new DebugWatchStore.State(expressions, consented, enabled));
    }
}
