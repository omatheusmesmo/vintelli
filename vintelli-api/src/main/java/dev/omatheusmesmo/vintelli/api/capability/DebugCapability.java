package dev.omatheusmesmo.vintelli.api.capability;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Starts or attaches to a debug session and exposes its state without leaking
 * a debugger protocol implementation into the application API. A session
 * created by {@link #launch(DebugRequest, Consumer)} owns its run handle and
 * stops that run when disconnected or cancelled. A session created by
 * {@link #attach(AttachRequest, Consumer)} only detaches from the existing
 * loopback debuggee and never terminates that process.
 */
public interface DebugCapability extends ProviderDescriptor {

    /**
     * Starts the requested run suspended, attaches a debugger and returns once
     * the session is configured.
     *
     * @param request run configuration and project directory
     * @param outputLines receives output from the debuggee
     * @return the live session, or a failure with a reason the caller can show
     */
    CapabilityResult<DebugSession> launch(DebugRequest request, Consumer<String> outputLines);

    /**
     * Attaches to a debuggee already listening on loopback. The request carries
     * no host field, so implementations cannot connect to a remote address.
     *
     * @param request target port and display label
     * @param outputLines receives output from the debuggee when the adapter provides it
     * @return the live session, or a failure with a reason the caller can show
     */
    CapabilityResult<DebugSession> attach(AttachRequest request, Consumer<String> outputLines);

    /**
     * @return immutable snapshots of the sessions currently retained by the provider
     */
    List<DebugSessionSnapshot> snapshot();

    /**
     * Replaces the complete breakpoint set for one source file in every live session.
     * Lines use the DAP convention and are one based. The returned locations include
     * adapter verification state; adapters that have not answered remain pending.
     */
    default CapabilityResult<List<SourceBreakpoint>> setBreakpoints(String sourcePath,
            List<SourceBreakpoint> breakpoints) {
        return CapabilityResult.failed(new CapabilityFailure("Source breakpoints are not supported", sourcePath));
    }

    /**
     * Reconciles the provider's complete source snapshot. Sources previously
     * known by the provider but omitted from this snapshot are cleared.
     */
    default CapabilityResult<Map<String, List<SourceBreakpoint>>> replaceBreakpoints(
            Map<String, List<SourceBreakpoint>> completeSources) {
        Map<String, List<SourceBreakpoint>> result = new java.util.TreeMap<>();
        if (completeSources != null) {
            for (Map.Entry<String, List<SourceBreakpoint>> source : completeSources.entrySet()) {
                CapabilityResult<List<SourceBreakpoint>> applied = setBreakpoints(source.getKey(), source.getValue());
                if (applied instanceof CapabilityResult.Failed<List<SourceBreakpoint>> failed) {
                    return CapabilityResult.failed(failed.failure());
                }
                result.put(source.getKey(), ((CapabilityResult.Ok<List<SourceBreakpoint>>) applied).value());
            }
        }
        return CapabilityResult.ok(Map.copyOf(result));
    }

    /**
     * Applies the exception breakpoint choice to every live session and keeps it for sessions
     * started later, which send it before their configuration completes. Providers send only the
     * filters the adapter advertises; the returned value holds the filters actually in effect, so
     * a requested filter missing from it is unsupported.
     */
    default CapabilityResult<ExceptionBreakpoints> setExceptionBreakpoints(ExceptionBreakpoints breakpoints) {
        return CapabilityResult.failed(new CapabilityFailure("Exception breakpoints are not supported", ""));
    }

    enum State {
        STARTING,
        ATTACHING,
        EXECUTING,
        STOPPED,
        RUNNING,
        TERMINATED,
        DISCONNECTED,
        FAILED
    }

    enum SteppingAction { RESUME, PAUSE, STEP_OVER, STEP_INTO, STEP_OUT }

    /**
     * Which exceptions suspend the debuggee: those no frame catches, those a frame catches, or both.
     * Uncaught exceptions are on by default.
     */
    record ExceptionBreakpoints(boolean uncaught, boolean caught) {
        public static final ExceptionBreakpoints DEFAULT = new ExceptionBreakpoints(true, false);

        /**
         * The message for a provider's answer to this request: the failure, or the requested filters the answer
         * lacks. Empty when the answer puts every requested filter in effect.
         */
        public Optional<String> reportOf(CapabilityResult<ExceptionBreakpoints> answer) {
            if (answer instanceof CapabilityResult.Failed<ExceptionBreakpoints> failed) {
                return Optional.of("Exception breakpoints not applied: " + failed.failure().reason());
            }
            if (!(answer instanceof CapabilityResult.Ok<ExceptionBreakpoints> ok)) {
                return Optional.empty();
            }
            List<String> unsupported = new ArrayList<>();
            if (uncaught && !ok.value().uncaught()) unsupported.add("uncaught");
            if (caught && !ok.value().caught()) unsupported.add("caught");
            return unsupported.isEmpty() ? Optional.empty() : Optional.of(
                    "The debug adapter does not support breaking on " + String.join(" or ", unsupported) + " exceptions");
        }
    }

    /**
     * The exception a session is suspended on.
     *
     * @param type the exception class, empty when the adapter reported only a description
     * @param message the exception message or the adapter's description
     */
    record ExceptionStop(String type, String message) {
        public ExceptionStop {
            type = type == null ? "" : type.strip();
            message = message == null ? "" : message.strip();
        }

        public String summary() {
            String detail = type.isEmpty() ? message : message.isEmpty() ? type : type + ": " + message;
            return detail.isEmpty() ? "Exception" : "Exception: " + detail;
        }
    }

    record DebugFrame(String name, String sourcePath, int line, int column, int frameId) {
        public DebugFrame {
            name = name == null ? "" : name;
            sourcePath = sourcePath == null ? "" : sourcePath;
            if (line < 1 || column < 1) throw new IllegalArgumentException("DAP frame locations are one based");
        }

        public DebugFrame(String name, String sourcePath, int line, int column) {
            this(name, sourcePath, line, column, 0);
        }
    }

    /**
     * One call on a stopped line that Step Into can enter. Lines and columns are one based; a zero means the
     * adapter did not report it. {@code endColumn} is the column after the last character of the call.
     *
     * @param id the identifier {@link DebugSession#stepInto(int)} takes, valid for the current stop only
     */
    record StepInTarget(int id, String label, int line, int column, int endLine, int endColumn) {
        public StepInTarget {
            label = label == null ? "" : label;
            line = Math.max(0, line);
            column = Math.max(0, column);
            endLine = Math.max(0, endLine);
            endColumn = Math.max(0, endColumn);
        }
    }

    record DebugScope(String name, int variablesReference, boolean expensive) {
        public DebugScope { name = name == null ? "" : name; }
    }

    record DebugVariable(String name, String value, String type, int variablesReference, boolean hasChildren) {
        public DebugVariable {
            name = name == null ? "" : name;
            value = value == null ? "" : value;
            type = type == null ? "" : type;
        }
    }

    record DebugCapabilities(boolean resume, boolean pause, boolean stepOver, boolean stepInto, boolean stepOut,
            boolean pauseKnown, boolean stepInTargets) {
        public DebugCapabilities(boolean resume, boolean pause, boolean stepOver, boolean stepInto, boolean stepOut) {
            this(resume, pause, stepOver, stepInto, stepOut, true);
        }

        public DebugCapabilities(boolean resume, boolean pause, boolean stepOver, boolean stepInto, boolean stepOut,
                boolean pauseKnown) {
            this(resume, pause, stepOver, stepInto, stepOut, pauseKnown, false);
        }

        public boolean supports(SteppingAction action) {
            return switch (action) {
                case RESUME -> resume;
                case PAUSE -> pauseKnown && pause;
                case STEP_OVER -> stepOver;
                case STEP_INTO -> stepInto;
                case STEP_OUT -> stepOut;
            };
        }

        public boolean known(SteppingAction action) {
            return action != SteppingAction.PAUSE || pauseKnown;
        }
    }

    enum BreakpointState { PENDING, VERIFIED, REJECTED }

    /**
     * A source line breakpoint. A non-blank {@code logMessage} makes it a logpoint: the adapter prints
     * the message, interpolating {@code {expression}} parts, and the program is not suspended.
     *
     * @param condition a Java condition that must hold for the breakpoint to trigger, or empty
     * @param logMessage one line printed on each hit instead of suspending, or empty
     * @param hitCondition a positive hit count such as {@code 3}, optionally with an operator
     *        ({@code >=}, {@code >}, {@code ==}, {@code <=}, {@code <}, {@code %}), or empty
     * @param enabled false for a breakpoint the user disabled: it is kept, but providers never send it to an adapter
     */
    record SourceBreakpoint(String sourcePath, int line, BreakpointState state, String message,
            Integer resolvedLine, String resolvedSourcePath, String condition, String logMessage,
            String hitCondition, boolean enabled) {
        public static final int MAX_CONDITION_LENGTH = 500;
        public static final int MAX_LOG_MESSAGE_LENGTH = 500;
        public static final int MAX_HIT_CONDITION_LENGTH = 20;
        private static final Pattern HIT_CONDITION =
                Pattern.compile("(?:==|>=|<=|>|<|%)?\\s*[1-9][0-9]{0,8}");

        public SourceBreakpoint {
            if (sourcePath == null || sourcePath.isBlank()) {
                throw new IllegalArgumentException("Breakpoint source path is required");
            }
            sourcePath = sourcePath.trim();
            if (line < 1) {
                throw new IllegalArgumentException("Breakpoint lines are one based");
            }
            if (resolvedLine != null && resolvedLine < 1) {
                throw new IllegalArgumentException("Resolved breakpoint lines are one based");
            }
            state = state == null ? BreakpointState.PENDING : state;
            message = message == null ? "" : message;
            resolvedSourcePath = resolvedSourcePath == null || resolvedSourcePath.isBlank()
                    ? sourcePath : resolvedSourcePath.trim();
            condition = normalizeLine(condition, "condition", MAX_CONDITION_LENGTH);
            logMessage = normalizeLine(logMessage, "log message", MAX_LOG_MESSAGE_LENGTH);
            hitCondition = normalizeLine(hitCondition, "hit count", MAX_HIT_CONDITION_LENGTH);
            if (!hitCondition.isEmpty() && !isValidHitCondition(hitCondition)) {
                throw new IllegalArgumentException(
                        "A breakpoint hit count is a positive number such as 3, optionally after >=, >, ==, <=, < or %");
            }
        }

        public SourceBreakpoint(String sourcePath, int line, BreakpointState state, String message,
                Integer resolvedLine, String resolvedSourcePath, String condition, String logMessage,
                String hitCondition) {
            this(sourcePath, line, state, message, resolvedLine, resolvedSourcePath, condition, logMessage,
                    hitCondition, true);
        }

        public SourceBreakpoint(String sourcePath, int line, BreakpointState state, String message,
                Integer resolvedLine, String resolvedSourcePath, String condition) {
            this(sourcePath, line, state, message, resolvedLine, resolvedSourcePath, condition, "", "");
        }

        public SourceBreakpoint(String sourcePath, int line, BreakpointState state, String message,
                Integer resolvedLine, String resolvedSourcePath) {
            this(sourcePath, line, state, message, resolvedLine, resolvedSourcePath, "", "", "");
        }

        public SourceBreakpoint(String sourcePath, int line) {
            this(sourcePath, line, BreakpointState.PENDING, "", null, sourcePath, "", "", "");
        }

        public SourceBreakpoint(String sourcePath, int line, BreakpointState state, String message) {
            this(sourcePath, line, state, message, null, sourcePath, "", "", "");
        }

        /** True when the breakpoint prints a message and never suspends. */
        public boolean isLogpoint() {
            return !logMessage.isEmpty();
        }

        /** A copy of this breakpoint with the adapter's verdict, keeping condition, log message and hit count. */
        public SourceBreakpoint withOutcome(BreakpointState newState, String newMessage, Integer newResolvedLine,
                String newResolvedSourcePath) {
            return new SourceBreakpoint(sourcePath, line, newState, newMessage, newResolvedLine,
                    newResolvedSourcePath, condition, logMessage, hitCondition, enabled);
        }

        /** A pending copy of this breakpoint on another one based line, keeping its condition, log message and hit count. */
        public SourceBreakpoint pendingAt(int newLine, String newMessage) {
            return new SourceBreakpoint(sourcePath, newLine, BreakpointState.PENDING, newMessage, null,
                    sourcePath, condition, logMessage, hitCondition, enabled);
        }

        /** A copy of this breakpoint that providers send, or keep without sending when {@code value} is false. */
        public SourceBreakpoint withEnabled(boolean value) {
            return new SourceBreakpoint(sourcePath, line, state, message, resolvedLine, resolvedSourcePath,
                    condition, logMessage, hitCondition, value);
        }

        public static boolean isValidHitCondition(String value) {
            return value != null && value.length() <= MAX_HIT_CONDITION_LENGTH
                    && HIT_CONDITION.matcher(value.strip()).matches();
        }

        private static String normalizeLine(String value, String name, int maxLength) {
            String trimmed = value == null ? "" : value.strip();
            if (trimmed.indexOf('\n') >= 0 || trimmed.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("A breakpoint " + name + " must be one line");
            }
            if (trimmed.length() > maxLength) {
                throw new IllegalArgumentException("A breakpoint " + name + " can have at most "
                        + maxLength + " characters");
            }
            return trimmed;
        }
    }

    /** Why an expression is evaluated: typed into the console, or read as a watch at every stop. */
    enum EvaluationContext { REPL, WATCH }

    /**
     * An expression to evaluate in one stack frame of a suspended thread. Evaluation runs code in
     * the debuggee, so providers require {@code confirmed} to be true.
     *
     * @param frameId the frame reported by {@link DebugSession#stackTrace(int)}
     * @param expression one line of Java source, at most {@link #MAX_EXPRESSION_LENGTH} characters
     * @param expectedInspectionGeneration the stop the frame was read from; a newer stop rejects the request
     * @param confirmed true only after the user explicitly approved running the expression
     * @param context why the expression runs; null means {@link EvaluationContext#REPL}
     */
    record EvaluationRequest(int frameId, String expression, long expectedInspectionGeneration, boolean confirmed,
            EvaluationContext context) {
        public static final int MAX_EXPRESSION_LENGTH = 1000;

        public EvaluationRequest(int frameId, String expression, long expectedInspectionGeneration, boolean confirmed) {
            this(frameId, expression, expectedInspectionGeneration, confirmed, EvaluationContext.REPL);
        }

        public EvaluationRequest {
            if (frameId < 0) {
                throw new IllegalArgumentException("Frame identifiers are not negative");
            }
            expression = expression == null ? "" : expression.strip();
            if (expression.isEmpty()) {
                throw new IllegalArgumentException("An expression is required");
            }
            if (expression.indexOf('\n') >= 0 || expression.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("An expression must be one line");
            }
            if (expression.length() > MAX_EXPRESSION_LENGTH) {
                throw new IllegalArgumentException("An expression can have at most " + MAX_EXPRESSION_LENGTH
                        + " characters");
            }
            context = context == null ? EvaluationContext.REPL : context;
        }
    }

    /** The debuggee's answer to an evaluation; {@code truncated} is set when the value was shortened. */
    record EvaluationResult(String value, String type, boolean truncated) {
        public EvaluationResult {
            value = value == null ? "" : value;
            type = type == null ? "" : type;
        }
    }

    /** Longest value a caller may assign to a variable while the debuggee is suspended. */
    int MAX_SET_VALUE_LENGTH = 1000;

    record DebugRequest(RunCapability.RunRequest runRequest, String label) {

        public DebugRequest {
            Objects.requireNonNull(runRequest, "runRequest");
            label = label == null || label.isBlank() ? runRequest.configurationName() : label.trim();
        }
    }

    record AttachRequest(int port, String label) {

        public AttachRequest {
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("Debug port must be between 1 and 65535");
            }
            label = label == null || label.isBlank() ? "127.0.0.1:" + port : label.trim();
        }
    }

    record DebugThread(int id, String name) {

        public DebugThread {
            name = name == null ? "" : name;
        }
    }

    record DebugSessionSnapshot(String id, String configurationName, State state,
            List<DebugThread> threads, String reason, String stoppedReason,
            int stoppedThreadId, DebugFrame currentFrame, DebugCapabilities capabilities) {

        public DebugSessionSnapshot {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(configurationName, "configurationName");
            Objects.requireNonNull(state, "state");
            threads = threads == null ? List.of() : List.copyOf(threads);
            reason = reason == null ? "" : reason;
            stoppedReason = stoppedReason == null ? "" : stoppedReason;
            capabilities = capabilities == null ? new DebugCapabilities(false, false, false, false, false, true) : capabilities;
        }

        public DebugSessionSnapshot(String id, String configurationName, State state,
                List<DebugThread> threads, String reason, String stoppedReason) {
            this(id, configurationName, state, threads, reason, stoppedReason, 0, null,
                    new DebugCapabilities(false, false, false, false, false, true));
        }
    }

    interface DebugSession {

        DebugSessionSnapshot snapshot();

        /** Changes whenever a new stopped event supersedes outstanding inspection requests. */
        default long inspectionGeneration() { return 0L; }

        CapabilityResult<List<DebugThread>> threads();

        default CapabilityResult<List<DebugFrame>> stackTrace(int threadId) { return unsupportedList("Stack trace"); }
        default CapabilityResult<List<DebugScope>> scopes(int frameId) { return unsupportedList("Scopes"); }
        default CapabilityResult<List<DebugVariable>> variables(int variablesReference) {
            return CapabilityResult.failed(new CapabilityFailure("Variables are not supported", ""));
        }
        default CapabilityResult<Boolean> selectFrame(DebugFrame frame) { return unsupported("Frame selection"); }
        default CapabilityResult<Boolean> selectFrame(DebugFrame frame, long expectedInspectionGeneration) {
            if (inspectionGeneration() != expectedInspectionGeneration) {
                return CapabilityResult.failed(new CapabilityFailure("The debug stop changed before frame selection", ""));
            }
            return selectFrame(frame);
        }

        /**
         * Evaluates one expression in the requested frame of the current stop. Providers reject
         * requests without confirmation, for a frame from an earlier stop, and results that arrive
         * after the debuggee resumed.
         */
        default CapabilityResult<EvaluationResult> evaluate(EvaluationRequest request) {
            return CapabilityResult.failed(new CapabilityFailure("Evaluation is not supported", ""));
        }

        /**
         * Assigns a Java expression to one variable of the current stop and returns the value and type the
         * debuggee reports afterwards. Providers reject an assignment for an earlier stop, one that the
         * adapter does not support, and a result that arrives after the debuggee resumed; a refused
         * assignment leaves the variable unchanged.
         *
         * @param variablesReference the container reported by {@link #scopes(int)} or {@link #variables(int)}
         * @param name the variable name inside that container
         * @param value one line of Java source, at most {@link #MAX_SET_VALUE_LENGTH} characters
         * @param expectedInspectionGeneration the stop the variable was read from; a newer stop rejects the request
         */
        default CapabilityResult<DebugVariable> setVariable(int variablesReference, String name, String value,
                long expectedInspectionGeneration) {
            return CapabilityResult.failed(new CapabilityFailure("Setting a value is not supported", ""));
        }

        /** The exception the session is suspended on, empty while running or when the stop is not an exception. */
        default Optional<ExceptionStop> exceptionStop() { return Optional.empty(); }

        default CapabilityResult<Boolean> resume() { return unsupported("Resume"); }
        default CapabilityResult<Boolean> pause() { return unsupported("Pause"); }
        default CapabilityResult<Boolean> stepOver() { return unsupported("Step over"); }
        default CapabilityResult<Boolean> stepInto() { return unsupported("Step into"); }
        default CapabilityResult<Boolean> stepOut() { return unsupported("Step out"); }

        /** The calls of the frame's current line that Step Into can choose between. */
        default CapabilityResult<List<StepInTarget>> stepInTargets(int frameId) {
            return unsupportedList("Step into targets");
        }

        /** Steps into exactly the call that {@link #stepInTargets(int)} reported under {@code targetId}. */
        default CapabilityResult<Boolean> stepInto(int targetId) { return unsupported("Step into target"); }

        /**
         * Resumes the suspended debuggee until it reaches the line, which is one based. The line is a temporary
         * breakpoint the provider never persists and removes at the next stop, resume to end, disconnect or
         * failure. A line the adapter does not verify fails and leaves the session suspended.
         */
        default CapabilityResult<Boolean> runToCursor(String sourcePath, int line) { return unsupported("Run to cursor"); }

        private static CapabilityResult<Boolean> unsupported(String action) {
            return CapabilityResult.failed(new CapabilityFailure(action + " is not supported", ""));
        }

        private static <T> CapabilityResult<List<T>> unsupportedList(String action) {
            return CapabilityResult.failed(new CapabilityFailure(action + " is not supported", ""));
        }

        /**
         * Detaches from the adapter. A launch-owned run is cancelled as part of
         * cleanup; an externally started debuggee remains running.
         */
        CapabilityResult<Boolean> disconnect();

        /** Requests the same ownership-aware cleanup as {@link #disconnect()}. */
        void cancel();
    }
}
