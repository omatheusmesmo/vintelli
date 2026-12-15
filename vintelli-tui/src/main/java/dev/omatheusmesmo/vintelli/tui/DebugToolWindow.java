package dev.omatheusmesmo.vintelli.tui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugFrame;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugScope;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugVariable;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugThread;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSession;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSessionSnapshot;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationRequest;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.EvaluationResult;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Text;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import dev.tamboui.widgets.paragraph.Paragraph;
import jakarta.inject.Inject;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import jakarta.annotation.PreDestroy;

/** Bounded, on-demand debugger inspection view. Painting only reads cached snapshots. */
@Singleton
public final class DebugToolWindow implements ToolWindow {
    private static final int MAX_VARIABLE_DEPTH = 16;
    private static final int MAX_VARIABLE_ROWS = 200;
    private static final String VALUE_NOT_SET = "Value not set: the debugger moved on";
    private static final String DEBUG_GLYPH = "";
    private final Provider<ShellThemes> themes;
    private final RunToolWindow run;
    private final UiWorkQueue uiWork;
    private final BuiltinEditor editor;
    private final ThreadPoolExecutor requests = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardOldestPolicy());
    private final AtomicLong generation = new AtomicLong();
    private volatile String status = "No debug session is active";
    private volatile List<DebugThread> threads = List.of();
    private volatile List<DebugFrame> frames = List.of();
    private volatile List<DebugScope> scopes = List.of();
    private final Map<Integer, List<DebugVariable>> variableCache = new HashMap<>();
    private final Set<Integer> expandedReferences = new HashSet<>();
    private volatile int threadIndex;
    private volatile int frameIndex;
    private volatile int selection;
    private volatile Future<?> pending;
    private volatile String selectedSessionId = "";
    private volatile long selectedInspectionGeneration = -1;
    private final DebugEvaluationPrompt evaluation = new DebugEvaluationPrompt();
    private volatile String evaluatedExpression;
    private volatile CapabilityResult<EvaluationResult> evaluationResult;
    private volatile long evaluationStop = -1;
    private final DebugValuePrompt setValue = new DebugValuePrompt();
    private int setValueParent;
    private final DebugWatches watches;
    private final DebugValuePrompt watchInput = new DebugValuePrompt();
    private int watchEditIndex = -1;
    private boolean watchConsentPending;
    private final ThreadPoolExecutor watchRequests = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardOldestPolicy());
    private final AtomicLong watchToken = new AtomicLong();
    private volatile Future<?> watchPending;

    public DebugToolWindow(Provider<ShellThemes> themes, RunToolWindow run, UiWorkQueue uiWork) {
        this(themes, run, uiWork, null);
    }

    public DebugToolWindow(Provider<ShellThemes> themes, RunToolWindow run, UiWorkQueue uiWork, BuiltinEditor editor) {
        this(themes, run, uiWork, editor, DebugWatchStore.unsaved());
    }

    @Inject
    public DebugToolWindow(Provider<ShellThemes> themes, RunToolWindow run, UiWorkQueue uiWork, BuiltinEditor editor,
            DebugWatchStore watchStore) {
        this.themes = themes; this.run = run; this.uiWork = uiWork; this.editor = editor;
        this.watches = new DebugWatches(watchStore);
        run.bindDebugStop(this::debugStopped);
    }

    private void debugStopped(DebugSession session) {
        if (!watches.enabled() || session != run.activeDebugSession()) return;
        refresh();
    }

    @Override public String id() { return "debug"; }
    @Override public String title() { return "Debug"; }
    @Override public char shortcut() { return '3'; }
    @Override public int ordinal() { return 1; }
    @Override public String icon() { return DEBUG_GLYPH; }

    @Override public boolean capturesInput() { return true; }
    @Override public boolean claimsQuitChord() { return false; }

    @PreDestroy void close() { requests.shutdownNow(); watchRequests.shutdownNow(); }

    String statusMessage() { return status; }

    @Override public boolean shouldHandleKeyBeforeShell(KeyEvent event) {
        return isSetValueKey(event) || (setValue.active() || watchInput.active()) && Keys.is(event, KeyCode.ESCAPE);
    }

    private static boolean isSetValueKey(KeyEvent event) {
        return Keys.is(event, KeyCode.F2) && !event.hasShift() && !event.hasCtrl() && !event.hasAlt();
    }

    @Override public boolean performAction(String actionId) {
        if (!KeyActions.DEBUG_SET_VALUE.equals(actionId)) return false;
        startSetValue();
        return true;
    }

    @Override public boolean actionAvailable(String actionId) {
        return !KeyActions.DEBUG_SET_VALUE.equals(actionId) || variableAt(selectedRowId()) != null;
    }

    @Override public boolean handleKey(KeyEvent event) {
        if (setValue.active()) { handleSetValueKey(event); return true; }
        if (watchInput.active()) { handleWatchInputKey(event); return true; }
        if (watchConsentPending) { handleWatchConsentKey(event); return true; }
        if (evaluation.active()) { handleEvaluationKey(event); return true; }
        if (isSetValueKey(event)) { startSetValue(); return true; }
        if (event.isCharIgnoreCase('e')) { startEvaluation(); return true; }
        if (event.isCharIgnoreCase('u')) { toggleExceptionBreakpoint(false); return true; }
        if (event.isCharIgnoreCase('c')) { toggleExceptionBreakpoint(true); return true; }
        if (event.isCharIgnoreCase('w')) { toggleWatches(); return true; }
        if (event.isChar('+') || Keys.is(event, KeyCode.INSERT)) { startWatchInput(-1); return true; }
        if (Keys.is(event, KeyCode.DELETE)) { removeSelectedWatch(); return true; }
        List<String> rows = renderModel(Rect.ZERO).rows();
        if (Keys.is(event, KeyCode.UP) || event.isCharIgnoreCase('k')) { selection = Math.max(0, selection - 1); return true; }
        if (Keys.is(event, KeyCode.DOWN) || event.isCharIgnoreCase('j')) { selection = Math.min(Math.max(0, rows.size()-1), selection + 1); return true; }
        if (Keys.is(event, KeyCode.ENTER) || event.isCharIgnoreCase(' ')) { activateSelected(rows); return true; }
        if (event.isCharIgnoreCase('r')) { refresh(); return true; }
        return false;
    }

    @Override public boolean handleMouse(MouseEvent event) {
        return handleMouse(event, Rect.ZERO);
    }

    @Override public boolean handleMouse(MouseEvent event, Rect area) {
        RenderModel model = renderModel(area);
        if (event.isScroll() && (event.kind() == MouseEventKind.SCROLL_UP || event.kind() == MouseEventKind.SCROLL_DOWN)) {
            if (model.rows().isEmpty()) return false;
            selection = Math.clamp(selection + (event.kind() == MouseEventKind.SCROLL_UP ? -3 : 3), 0, model.rows().size() - 1);
            return true;
        }
        if (!event.isClick() || !event.isLeftButton() || event.y() < area.y() || event.y() >= area.bottom()) return false;
        int line = event.y() - area.y() + model.scrollOffset();
        int row = model.rowLineIndexes().indexOf(line);
        if (row < 0) return false;
        selection = row;
        activateSelected(model.rows());
        return true;
    }

    private void startSetValue() {
        DebugSession session = run.activeDebugSession();
        DebugSessionSnapshot snapshot = session == null ? null : session.snapshot();
        boolean inspectable = snapshot != null && snapshot.state() == DebugCapability.State.STOPPED
                && snapshot.id().equals(selectedSessionId) && selectedInspectionGeneration == session.inspectionGeneration();
        if (!inspectable) { status = "Stop at a breakpoint and inspect the variables before setting a value"; return; }
        String id = selectedRowId();
        DebugVariable variable = variableAt(id);
        if (variable == null) { status = "Select a variable to set its value"; return; }
        setValueParent = Integer.parseInt(id.split(":")[2]);
        setValue.start(variable.name(), variable.value());
        status = "Type the new value of " + variable.name() + "; Enter applies it, Esc cancels";
    }

    private String selectedRowId() {
        List<String> rows = renderModel(Rect.ZERO).rows();
        int row = Math.clamp(selection, 0, Math.max(0, rows.size() - 1));
        return rows.isEmpty() ? "" : rows.get(row);
    }

    private DebugVariable variableAt(String rowId) {
        return rowId.startsWith("variable:") ? variableOf(rowId) : null;
    }

    private DebugVariable variableOf(String rowId) {
        String[] parts = rowId.split(":");
        if (parts.length < 4) {
            return null;
        }
        List<DebugVariable> siblings = variableCache.getOrDefault(Integer.parseInt(parts[2]), List.of());
        int index = Integer.parseInt(parts[3]);
        return index < siblings.size() ? siblings.get(index) : null;
    }

    private void handleSetValueKey(KeyEvent event) {
        switch (OverlayInput.key(event)) {
            case ESCAPE -> { setValue.cancel(); status = "Set value cancelled"; }
            case ENTER -> applySetValue();
            case BACKSPACE -> setValue.backspace();
            case TEXT -> setValue.type(event.codePoint());
            default -> { }
        }
    }

    private void applySetValue() {
        String name = setValue.variableName();
        int parent = setValueParent;
        Optional<String> value = setValue.submit();
        if (value.isEmpty()) { status = "Set value cancelled: the value is empty"; return; }
        DebugSession session = run.activeDebugSession();
        if (session == null) { status = "Setting a value needs a stopped frame"; return; }
        long inspectionGeneration = session.inspectionGeneration();
        if (inspectionGeneration != selectedInspectionGeneration || session.snapshot().state() != DebugCapability.State.STOPPED) {
            status = "The debug stop changed; press r to inspect again";
            return;
        }
        String settingStatus = "Setting " + name + "...";
        status = settingStatus;
        long token = generation.incrementAndGet();
        request(session, token, inspectionGeneration,
                () -> session.setVariable(parent, name, value.get(), inspectionGeneration), result -> {
                    if (result instanceof CapabilityResult.Ok<DebugVariable> ok) {
                        reloadVariables(session, inspectionGeneration,
                                "Set " + name + " = " + ok.value().value());
                    } else {
                        status = "Set value failed: "
                                + ((CapabilityResult.Failed<DebugVariable>) result).failure().reason();
                    }
                }, () -> {
                    if (generation.get() == token && settingStatus.equals(status)) status = VALUE_NOT_SET;
                });
    }

    private void reloadVariables(DebugSession session, long inspectionGeneration, String message) {
        List<Integer> references = List.copyOf(expandedReferences);
        long token = generation.incrementAndGet();
        status = message;
        request(session, token, inspectionGeneration, () -> loadAll(session, references), result -> {
            if (result instanceof CapabilityResult.Ok<Map<Integer, List<DebugVariable>>> ok) {
                variableCache.clear();
                variableCache.putAll(ok.value());
                expandedReferences.retainAll(ok.value().keySet());
                reevaluateWatches();
            }
        });
    }

    private static CapabilityResult<Map<Integer, List<DebugVariable>>> loadAll(DebugSession session,
            List<Integer> references) {
        Map<Integer, List<DebugVariable>> loaded = new HashMap<>();
        for (int reference : references) {
            if (session.variables(reference) instanceof CapabilityResult.Ok<List<DebugVariable>> ok) {
                loaded.put(reference, ok.value().stream().limit(MAX_VARIABLE_ROWS).toList());
            }
        }
        return CapabilityResult.ok(loaded);
    }

    private void toggleExceptionBreakpoint(boolean caught) {
        if (editor == null) { status = "Exception breakpoints need the built-in editor"; return; }
        status = editor.toggleExceptionBreakpoint(caught, message -> uiWork.execute(() -> status = message));
    }

    private String exceptionBreakpointsLine() {
        if (editor == null) return "";
        DebugCapability.ExceptionBreakpoints exceptions = editor.exceptionBreakpoints();
        return "Break on exceptions: uncaught " + (exceptions.uncaught() ? "on" : "off")
                + ", caught " + (exceptions.caught() ? "on" : "off") + "  (u uncaught, c caught)";
    }

    private void startEvaluation() {
        DebugSession session = run.activeDebugSession();
        DebugSessionSnapshot snapshot = session == null ? null : session.snapshot();
        boolean inspectable = snapshot != null && snapshot.state() == DebugCapability.State.STOPPED
                && snapshot.id().equals(selectedSessionId) && selectedInspectionGeneration == session.inspectionGeneration()
                && !frames.isEmpty();
        if (!inspectable) { status = "Stop at a breakpoint and select a frame before evaluating"; return; }
        evaluation.start();
        status = "Type an expression for the selected frame; Enter reviews it";
    }

    private void handleEvaluationKey(KeyEvent event) {
        if (evaluation.phase() == DebugEvaluationPrompt.Phase.CONFIRM) {
            if (event.isCharIgnoreCase('y')) { evaluation.confirm().ifPresent(this::runEvaluation); }
            else { evaluation.cancel(); status = "Evaluation cancelled"; }
            return;
        }
        switch (OverlayInput.key(event)) {
            case ESCAPE -> { evaluation.cancel(); status = "Evaluation cancelled"; }
            case ENTER -> status = evaluation.submit()
                    ? "Run \"" + evaluation.text() + "\" in the debuggee? It executes code and may change state; y runs it, any other key cancels"
                    : "Evaluation cancelled: the expression is empty";
            case BACKSPACE -> evaluation.backspace();
            case TEXT -> evaluation.type(event.codePoint());
            default -> { }
        }
    }

    private void runEvaluation(String expression) {
        DebugSession session = run.activeDebugSession();
        if (session == null || frames.isEmpty()) { status = "Evaluation needs a stopped frame"; return; }
        long inspectionGeneration = session.inspectionGeneration();
        if (inspectionGeneration != selectedInspectionGeneration || session.snapshot().state() != DebugCapability.State.STOPPED) {
            status = "The debug stop changed; press r to inspect again";
            return;
        }
        DebugFrame frame = frames.get(Math.min(frameIndex, frames.size() - 1));
        EvaluationRequest evaluationRequest;
        try {
            evaluationRequest = new EvaluationRequest(frame.frameId(), expression, inspectionGeneration, true);
        } catch (IllegalArgumentException invalid) {
            status = "Evaluation rejected: " + invalid.getMessage();
            return;
        }
        evaluatedExpression = evaluationRequest.expression();
        evaluationStop = inspectionGeneration;
        evaluationResult = null;
        status = "Evaluating...";
        long token = generation.incrementAndGet();
        request(session, token, inspectionGeneration, () -> session.evaluate(evaluationRequest), result -> {
            evaluationResult = result;
            status = result instanceof CapabilityResult.Ok ? "Evaluation finished" : "Evaluation failed";
            reevaluateWatches();
        });
    }

    private List<String> evaluationLines(long currentGeneration) {
        List<String> lines = new ArrayList<>();
        if (evaluation.active()) {
            lines.add(evaluation.phase() == DebugEvaluationPrompt.Phase.CONFIRM
                    ? "Run \"" + evaluation.text() + "\" in the debuggee? y runs it, any other key cancels"
                    : "Evaluate: " + evaluation.text() + "_  (Enter reviews it, empty cancels)");
        }
        if (evaluatedExpression == null) return lines;
        lines.add("Evaluation: " + evaluatedExpression);
        CapabilityResult<EvaluationResult> result = evaluationResult;
        if (evaluationStop != currentGeneration) {
            lines.add("  discarded: the debug stop changed before the result arrived");
        } else if (result == null) {
            lines.add("  evaluating...");
        } else if (result instanceof CapabilityResult.Ok<EvaluationResult> ok) {
            EvaluationResult value = ok.value();
            lines.add("  = " + value.value() + (value.type().isBlank() ? "" : " : " + value.type())
                    + (value.truncated() ? " (truncated)" : ""));
        } else {
            lines.add("  failed: " + ((CapabilityResult.Failed<EvaluationResult>) result).failure().reason());
        }
        return lines;
    }

    private void clearEvaluation() {
        evaluation.cancel(); evaluatedExpression = null; evaluationResult = null; evaluationStop = -1;
    }

    private void refresh() {
        DebugSession session = run.activeDebugSession();
        if (session == null) {
            clearEvaluation();
            cancelPending(); generation.incrementAndGet(); selectedSessionId = ""; selectedInspectionGeneration = -1;
            status = "No debug session is active"; threads = List.of(); frames = List.of(); clearInspection();
            return;
        }
        DebugSessionSnapshot snapshot = session.snapshot();
        if (!snapshot.id().equals(selectedSessionId)) {
            clearEvaluation();
            cancelPending(); generation.incrementAndGet(); selectedSessionId = snapshot.id();
            selectedInspectionGeneration = -1;
            threads = List.of(); frames = List.of(); clearInspection(); threadIndex = frameIndex = selection = 0;
        }
        if (snapshot.state() != DebugCapability.State.STOPPED) {
            cancelPending(); generation.incrementAndGet();
            selectedInspectionGeneration = -1;
            threads = List.of(); frames = List.of(); clearInspection();
            status = snapshot.state() == DebugCapability.State.RUNNING || snapshot.state() == DebugCapability.State.EXECUTING
                    ? "Running - pause to inspect" : "Session " + snapshot.state().name().toLowerCase();
            return;
        }
        long inspectionGeneration = session.inspectionGeneration();
        if (selectedInspectionGeneration != inspectionGeneration) {
            cancelPending(); generation.incrementAndGet();
            selectedInspectionGeneration = inspectionGeneration;
            threads = List.of(); frames = List.of(); clearInspection();
            threadIndex = frameIndex = selection = 0;
        }
        status = "Loading threads...";
        long token = generation.incrementAndGet();
        request(session, token, inspectionGeneration, () -> session.threads(), result -> {
            if (result instanceof CapabilityResult.Ok<List<DebugThread>> ok) {
                threads = ok.value().stream().limit(100).toList();
                int stopped = snapshot.stoppedThreadId();
                threadIndex = 0;
                for (int i = 0; i < threads.size(); i++) if (threads.get(i).id() == stopped) { threadIndex = i; break; }
                loadFrames(session, token, inspectionGeneration);
            } else status = failure(result);
        });
    }

    private void loadFrames(DebugSession session, long token, long inspectionGeneration) {
        if (threads.isEmpty()) { status = "No threads"; return; }
        status = "Loading stack...";
        int threadId = threads.get(Math.min(threadIndex, threads.size()-1)).id();
        request(session, token, inspectionGeneration, () -> session.stackTrace(threadId), result -> {
            if (result instanceof CapabilityResult.Ok<List<DebugFrame>> ok) {
                frames = ok.value().stream().limit(200).toList();
                if (frames.isEmpty()) { status = "No stack frames"; return; }
                frameIndex = 0; loadScopes(session, token, inspectionGeneration);
            } else status = failure(result);
        });
    }

    private void loadScopes(DebugSession session, long token, long inspectionGeneration) {
        clearInspection();
        DebugFrame frame = frames.get(Math.min(frameIndex, frames.size()-1));
        // DAP frame identifiers are provider-owned; selectFrame updates the editor and the
        // provider's current frame while stack metadata stays protocol-neutral here.
        status = "Loading scopes...";
        request(session, token, inspectionGeneration, () -> session.selectFrame(frame, inspectionGeneration), result -> {
            if (!(result instanceof CapabilityResult.Ok<Boolean>)) { status = failure(result); return; }
            var bridge = run.debugEditorBridge();
            if (bridge != null) bridge.updateExecutionLocation(frame);
            evaluateWatches(session, frame, inspectionGeneration);
            request(session, token, inspectionGeneration, () -> session.scopes(frame.frameId()), scopeResult -> {
                if (scopeResult instanceof CapabilityResult.Ok<List<DebugScope>> ok) {
                    scopes = ok.value().stream().limit(32).toList(); status = scopes.isEmpty() ? "No scopes" : "Scopes loaded";
                } else status = failure(scopeResult);
            });
        });
    }

    private <T> void request(DebugSession expectedSession, long token, long expectedInspectionGeneration,
            Callable<CapabilityResult<T>> call, Consumer<CapabilityResult<T>> done) {
        request(expectedSession, token, expectedInspectionGeneration, call, done, () -> { });
    }

    private <T> void request(DebugSession expectedSession, long token, long expectedInspectionGeneration,
            Callable<CapabilityResult<T>> call, Consumer<CapabilityResult<T>> done, Runnable dropped) {
        cancelPending();
        pending = requests.submit(() -> {
            if (expectedSession == null || generation.get() != token || run.activeDebugSession() != expectedSession
                    || expectedSession.inspectionGeneration() != expectedInspectionGeneration
                    || expectedSession.snapshot().state() != DebugCapability.State.STOPPED) {
                uiWork.execute(dropped);
                return;
            }
            CapabilityResult<T> result;
            try { result = call.call(); }
            catch (Exception failure) { result = CapabilityResult.failed(new CapabilityFailure(
                    failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(), "")); }
            CapabilityResult<T> completed = result;
            uiWork.execute(() -> {
                if (generation.get() == token && run.activeDebugSession() == expectedSession
                        && expectedSession.snapshot().id().equals(selectedSessionId)
                        && expectedSession.snapshot().state() == DebugCapability.State.STOPPED
                        && expectedSession.inspectionGeneration() == expectedInspectionGeneration) {
                    done.accept(completed);
                } else {
                    dropped.run();
                }
            });
        });
    }

    private void cancelPending() { Future<?> current = pending; if (current != null) current.cancel(true); }

    private void activateSelected(List<String> currentRows) {
        DebugSession session = run.activeDebugSession();
        if (session == null || currentRows.isEmpty()) return;
        int watch = selectedWatch(currentRows);
        if (watch >= 0) { startWatchInput(watch); return; }
        if (!session.snapshot().id().equals(selectedSessionId)
                || session.inspectionGeneration() != selectedInspectionGeneration) {
            refresh();
            return;
        }
        if (selection >= currentRows.size()) return;
        String row = currentRows.get(selection);
        if (row.startsWith("thread:")) {
            threadIndex = Integer.parseInt(row.substring(7)); frames = List.of(); clearInspection();
            long token = generation.incrementAndGet(); loadFrames(session, token, selectedInspectionGeneration);
        } else if (row.startsWith("frame:")) {
            frameIndex = Integer.parseInt(row.substring(6));
            loadScopes(session, generation.incrementAndGet(), selectedInspectionGeneration);
        } else if (row.startsWith("scope:")) {
            int index = Integer.parseInt(row.substring(6));
            if (index < scopes.size()) toggleVariables(session, scopes.get(index).variablesReference());
        } else if (row.startsWith("variable:")) {
            int reference = Integer.parseInt(row.split(":")[1]);
            toggleVariables(session, reference);
        }
    }

    private void toggleVariables(DebugSession session, int reference) {
        if (reference <= 0) return;
        if (expandedReferences.contains(reference)) { expandedReferences.remove(reference); return; }
        if (variableCache.containsKey(reference)) { expandedReferences.add(reference); return; }
        loadVariables(session, reference, generation.incrementAndGet());
    }

    private void loadVariables(DebugSession session, int reference, long token) {
        if (reference <= 0) return;
        long inspectionGeneration = session.inspectionGeneration();
        status = "Loading variables...";
        request(session, token, inspectionGeneration, () -> session.variables(reference), result -> {
            if (result instanceof CapabilityResult.Ok<List<DebugVariable>> ok) {
                List<DebugVariable> loaded = ok.value().stream().limit(200).toList();
                variableCache.put(reference, loaded); expandedReferences.add(reference);
                status = loaded.isEmpty() ? "No variables" : "Variables loaded";
            } else status = failure(result);
        });
    }

    private void clearInspection() {
        scopes = List.of(); variableCache.clear(); expandedReferences.clear();
        cancelWatches(); watches.clearResults();
    }

    private void evaluateWatches(DebugSession session, DebugFrame frame, long stop) {
        cancelWatches();
        Optional<DebugWatches.Batch> planned = watches.planFor(frame.frameId(), stop);
        if (planned.isEmpty()) return;
        DebugWatches.Batch batch = planned.get();
        long token = watchToken.get();
        watchPending = watchRequests.submit(() -> {
            List<DebugWatches.Evaluated> rows = batch.run(session::evaluate);
            uiWork.execute(() -> {
                if (watchToken.get() == token && watchStopCurrent(session, stop)) {
                    watches.remember(stop, rows);
                }
            });
        });
    }

    private void reevaluateWatches() {
        cancelWatches();
        DebugSession session = run.activeDebugSession();
        if (session == null || frames.isEmpty() || !watches.enabled()) return;
        DebugSessionSnapshot snapshot = session.snapshot();
        boolean inspectable = snapshot.state() == DebugCapability.State.STOPPED && snapshot.id().equals(selectedSessionId)
                && selectedInspectionGeneration == session.inspectionGeneration();
        if (!inspectable) return;
        evaluateWatches(session, frames.get(Math.min(frameIndex, frames.size() - 1)), selectedInspectionGeneration);
    }

    private boolean watchStopCurrent(DebugSession session, long stop) {
        return run.activeDebugSession() == session && session.inspectionGeneration() == stop
                && session.snapshot().state() == DebugCapability.State.STOPPED
                && session.snapshot().id().equals(selectedSessionId);
    }

    private void cancelWatches() {
        watchToken.incrementAndGet();
        Future<?> current = watchPending;
        if (current != null) current.cancel(true);
    }

    private void toggleWatches() {
        try {
            if (watches.enabled()) {
                cancelWatches();
                watches.setEnabled(false);
                status = "Watches off";
            } else if (!watches.consented()) {
                watchConsentPending = true;
                status = "Watches run code in the debuggee at each stop; y allows them for this project, any other key keeps them off";
            } else {
                watches.setEnabled(true);
                status = "Watches on";
                reevaluateWatches();
            }
        } catch (IOException failure) {
            status = "Cannot save watches: " + failure.getMessage();
        }
    }

    private void handleWatchConsentKey(KeyEvent event) {
        watchConsentPending = false;
        if (!event.isCharIgnoreCase('y')) { status = "Watches stay off"; return; }
        try {
            watches.grantConsent();
            status = "Watches on";
            reevaluateWatches();
        } catch (IOException failure) {
            status = "Cannot save watches: " + failure.getMessage();
        }
    }

    private void startWatchInput(int index) {
        if (index < 0 && watches.expressions().size() >= DebugWatches.MAX_WATCHES) {
            status = "Watches are limited to " + DebugWatches.MAX_WATCHES + "; remove one first";
            return;
        }
        watchEditIndex = index;
        watchInput.start("watch", index < 0 ? "" : watches.expressions().get(index));
        status = "Type the watch expression; Enter saves, Escape cancels";
    }

    private void handleWatchInputKey(KeyEvent event) {
        switch (OverlayInput.key(event)) {
            case ESCAPE -> { watchInput.cancel(); status = "Watch cancelled"; }
            case ENTER -> applyWatchInput();
            case BACKSPACE -> watchInput.backspace();
            case TEXT -> watchInput.type(event.codePoint());
            default -> { }
        }
    }

    private void applyWatchInput() {
        int index = watchEditIndex;
        Optional<String> expression = watchInput.submit();
        if (expression.isEmpty()) { status = "Watch cancelled: the expression is empty"; return; }
        try {
            if (index < 0) { watches.add(expression.get()); status = "Watch added"; }
            else { watches.replace(index, expression.get()); status = "Watch updated"; }
        } catch (IllegalArgumentException invalid) {
            status = "Watch rejected: " + invalid.getMessage();
            return;
        } catch (IOException failure) {
            status = "Cannot save watches: " + failure.getMessage();
        }
        reevaluateWatches();
    }

    private void removeSelectedWatch() {
        int index = selectedWatch(renderModel(Rect.ZERO).rows());
        if (index < 0) { status = "Select a watch to remove"; return; }
        try {
            watches.remove(index);
            status = "Watch removed";
        } catch (IOException failure) {
            status = "Cannot save watches: " + failure.getMessage();
        }
        reevaluateWatches();
    }

    private int selectedWatch(List<String> rows) {
        if (rows.isEmpty()) return -1;
        String id = rows.get(Math.clamp(selection, 0, rows.size() - 1));
        return id.startsWith("watch:") ? Integer.parseInt(id.substring(6)) : -1;
    }

    private String watchHeadline() {
        if (watchConsentPending) {
            return "Watches: run them in the debuggee at each stop? y allows it for this project, any other key keeps them off";
        }
        if (watches.enabled()) return "Watches: on, evaluated at each stop (w turns them off; + adds, Enter edits, Delete removes)";
        if (watches.consented()) return "Watches: off (w turns them on; + adds, Enter edits, Delete removes)";
        return "Watches: off until allowed once for this project (w; they run code in the debuggee)";
    }

    private void appendWatches(List<String> lines, List<String> rows, List<Integer> selectableLines, long shownStop) {
        lines.add(watchHeadline());
        if (watchInput.active()) lines.add("Watch: " + watchInput.text() + "_  (Enter saves, empty cancels)");
        List<String> expressions = watches.expressions();
        for (int index = 0; index < expressions.size(); index++) {
            rows.add("watch:" + index); selectableLines.add(lines.size());
            lines.add("  " + expressions.get(index) + watchOutcome(index, shownStop));
        }
        if (expressions.isEmpty()) lines.add("  no watches; + adds one");
    }

    private String watchOutcome(int index, long shownStop) {
        if (!watches.enabled()) return "";
        Optional<CapabilityResult<EvaluationResult>> result = watches.resultAt(index, shownStop);
        if (result.isEmpty()) return " = not evaluated at this stop";
        if (result.get() instanceof CapabilityResult.Ok<EvaluationResult> ok) {
            EvaluationResult value = ok.value();
            return " = " + singleLine(value.value()) + (value.type().isBlank() ? "" : " : " + singleLine(value.type()))
                    + (value.truncated() ? " (truncated)" : "");
        }
        return " = failed: " + singleLine(((CapabilityResult.Failed<EvaluationResult>) result.get()).failure().reason());
    }

    private static String singleLine(String text) {
        return text.replace('\r', ' ').replace('\n', ' ');
    }

    private static String failure(CapabilityResult<?> result) {
        if (result instanceof CapabilityResult.Failed<?> failed) return "Inspection failed: " + failed.failure().reason();
        return "Inspection failed";
    }

    private RenderModel renderModel(Rect area) {
        DebugSession session = run.activeDebugSession();
        String headline = "No debug session: start one with Debug in the Run window";
        DebugSessionSnapshot snapshot = session == null ? null : session.snapshot();
        long inspectionGeneration = session == null ? -1 : session.inspectionGeneration();
        if (session != null) {
            headline = switch (snapshot.state()) {
                case RUNNING, EXECUTING -> "Running - pause to inspect";
                case FAILED -> "Failed - " + snapshot.reason();
                case TERMINATED, DISCONNECTED -> "No active debug session";
                case STOPPED -> snapshot.id().equals(selectedSessionId)
                        && selectedInspectionGeneration == inspectionGeneration
                        ? status : "Stopped - press r to inspect";
                default -> "Loading debug session...";
            };
        }
        List<String> lines = new ArrayList<>(); lines.add(headline);
        List<Integer> selectableLines = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        boolean inspectable = session != null && snapshot.state() == DebugCapability.State.STOPPED
                && snapshot.id().equals(selectedSessionId) && selectedInspectionGeneration == inspectionGeneration;
        if (session != null) {
            lines.add("Session: " + snapshot.configurationName() + "  State: " + snapshot.state());
            if (!snapshot.stoppedReason().isBlank()) lines.add("Reason: " + snapshot.stoppedReason());
            if (snapshot.state() == DebugCapability.State.STOPPED) {
                session.exceptionStop().ifPresent(stop -> lines.add(stop.summary()));
            }
        }
        String exceptionBreakpoints = exceptionBreakpointsLine();
        if (!exceptionBreakpoints.isEmpty()) lines.add(exceptionBreakpoints);
        lines.add("Threads");
        List<DebugThread> visibleThreads = inspectable ? threads : List.of();
        List<DebugFrame> visibleFrames = inspectable ? frames : List.of();
        List<DebugScope> visibleScopes = inspectable ? scopes : List.of();
        int[] remainingVariableRows = {MAX_VARIABLE_ROWS};
        for (int i = 0; i < visibleThreads.size(); i++) { rows.add("thread:" + i); selectableLines.add(lines.size()); lines.add("  " + visibleThreads.get(i).name()); }
        lines.add("Call stack");
        for (int i = 0; i < visibleFrames.size(); i++) { rows.add("frame:" + i); selectableLines.add(lines.size()); DebugFrame f=visibleFrames.get(i); lines.add("  " + f.name() + " @ " + f.sourcePath() + ":" + f.line()); }
        for (int i = 0; i < visibleScopes.size(); i++) {
            DebugScope scope = visibleScopes.get(i); rows.add("scope:" + i); selectableLines.add(lines.size());
            lines.add("  " + (expandedReferences.contains(scope.variablesReference()) ? "[-] " : scope.variablesReference() > 0 ? "[+] " : "    ") + scope.name());
            appendVariables(lines, selectableLines, rows, scope.variablesReference(), 1,
                    variableCache, expandedReferences, new HashSet<>(), remainingVariableRows);
        }
        if (session != null) {
            appendWatches(lines, rows, selectableLines, inspectable ? inspectionGeneration : -1);
            lines.addAll(evaluationLines(inspectionGeneration));
        }
        lines.add("j/k select  Enter inspect  r refresh  e evaluate  F2 set value");
        int currentSelection = Math.clamp(selection, 0, Math.max(0, rows.size() - 1));
        if (!rows.isEmpty()) {
            int selectedLine = selectableLines.get(currentSelection);
            String marked = "> " + lines.get(selectedLine).substring(2);
            int valueStart = marked.indexOf(" = ");
            lines.set(selectedLine, setValue.active() && valueStart >= 0
                    ? marked.substring(0, valueStart + 3) + setValue.text() + "_" : marked);
        }
        int viewport = Math.max(1, area.height());
        int selectedLine = currentSelection < selectableLines.size() ? selectableLines.get(currentSelection) : 0;
        int scrollOffset = Math.clamp(Math.max(0, selectedLine - viewport + 1), 0, Math.max(0, lines.size() - viewport));
        List<String> visible = lines.subList(scrollOffset, Math.min(lines.size(), scrollOffset + viewport));
        return new RenderModel(List.copyOf(visible), List.copyOf(rows), List.copyOf(selectableLines), scrollOffset);
    }

    @Override public void render(Frame frame, Rect area) {
        RenderModel model = renderModel(area);
        ShellThemes active = themes.get(); Style style = active.resolver("tool-window").toStyle();
        frame.renderWidget(Paragraph.builder().text(Text.from(String.join("\n", model.visibleLines()))).style(style).build(), area);
    }

    static void appendVariables(List<String> lines, List<Integer> selectableLines, List<String> rowIds,
            int reference, int depth, Map<Integer, List<DebugVariable>> cache,
            Set<Integer> expanded, Set<Integer> path, int[] remainingRows) {
        if (!expanded.contains(reference) || remainingRows[0] < 0) return;
        if (depth >= MAX_VARIABLE_DEPTH) {
            appendMarker(lines, depth, "maximum depth reached", remainingRows);
            return;
        }
        if (!path.add(reference)) {
            appendMarker(lines, depth, "cycle to reference " + reference, remainingRows);
            return;
        }
        List<DebugVariable> children = cache.getOrDefault(reference, List.of());
        for (int index = 0; index < children.size(); index++) {
            DebugVariable child = children.get(index);
            if (remainingRows[0] <= 0) {
                appendMarker(lines, depth, "variable limit reached", remainingRows);
                break;
            }
            rowIds.add("variable:" + child.variablesReference() + ":" + reference + ":" + index); selectableLines.add(lines.size());
            lines.add("  " + "  ".repeat(depth + 1)
                    + (child.hasChildren() ? expanded.contains(child.variablesReference()) ? "[-] " : "[+] " : "    ")
                    + child.name() + " = " + child.value() + (child.type().isBlank() ? "" : " : " + child.type()));
            remainingRows[0]--;
            if (child.hasChildren() && expanded.contains(child.variablesReference())) {
                if (remainingRows[0] <= 0) {
                    appendMarker(lines, depth + 1, "variable limit reached", remainingRows);
                    break;
                }
                appendVariables(lines, selectableLines, rowIds, child.variablesReference(), depth + 1,
                        cache, expanded, path, remainingRows);
            }
        }
        path.remove(reference);
    }

    private static void appendMarker(List<String> lines, int depth, String message, int[] remainingRows) {
        if (remainingRows[0] < 0) return;
        lines.add("  " + "  ".repeat(depth + 1) + "... [" + message + "]");
        remainingRows[0]--;
    }

    private record RenderModel(List<String> visibleLines, List<String> rows, List<Integer> rowLineIndexes,
            int scrollOffset) { }

    @Override public String actionForMouse(MouseEvent event) { return null; }
}
