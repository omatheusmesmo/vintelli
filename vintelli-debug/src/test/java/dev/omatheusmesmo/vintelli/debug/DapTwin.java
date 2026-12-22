package dev.omatheusmesmo.vintelli.debug;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.lsp4j.debug.Capabilities;
import org.eclipse.lsp4j.debug.EvaluateArguments;
import org.eclipse.lsp4j.debug.EvaluateResponse;
import org.eclipse.lsp4j.debug.ExceptionBreakpointsFilter;
import org.eclipse.lsp4j.debug.ExceptionDetails;
import org.eclipse.lsp4j.debug.ExceptionInfoArguments;
import org.eclipse.lsp4j.debug.ExceptionInfoResponse;
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsArguments;
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsResponse;
import org.eclipse.lsp4j.debug.ConfigurationDoneArguments;
import org.eclipse.lsp4j.debug.ContinueArguments;
import org.eclipse.lsp4j.debug.ContinueResponse;
import org.eclipse.lsp4j.debug.ContinuedEventArguments;
import org.eclipse.lsp4j.debug.DisconnectArguments;
import org.eclipse.lsp4j.debug.InitializeRequestArguments;
import org.eclipse.lsp4j.debug.NextArguments;
import org.eclipse.lsp4j.debug.PauseArguments;
import org.eclipse.lsp4j.debug.StackFrame;
import org.eclipse.lsp4j.debug.StackTraceArguments;
import org.eclipse.lsp4j.debug.StackTraceResponse;
import org.eclipse.lsp4j.debug.StepInArguments;
import org.eclipse.lsp4j.debug.StepInTarget;
import org.eclipse.lsp4j.debug.StepInTargetsArguments;
import org.eclipse.lsp4j.debug.StepInTargetsResponse;
import org.eclipse.lsp4j.debug.StepOutArguments;
import org.eclipse.lsp4j.debug.OutputEventArguments;
import org.eclipse.lsp4j.debug.StoppedEventArguments;
import org.eclipse.lsp4j.debug.TerminatedEventArguments;
import org.eclipse.lsp4j.debug.Thread;
import org.eclipse.lsp4j.debug.ThreadsResponse;
import org.eclipse.lsp4j.debug.SetBreakpointsArguments;
import org.eclipse.lsp4j.debug.SetBreakpointsResponse;
import org.eclipse.lsp4j.debug.SourceBreakpoint;
import org.eclipse.lsp4j.debug.Breakpoint;
import org.eclipse.lsp4j.debug.Source;
import org.eclipse.lsp4j.debug.ScopesArguments;
import org.eclipse.lsp4j.debug.ScopesResponse;
import org.eclipse.lsp4j.debug.Scope;
import org.eclipse.lsp4j.debug.SetVariableArguments;
import org.eclipse.lsp4j.debug.SetVariableResponse;
import org.eclipse.lsp4j.debug.VariablesArguments;
import org.eclipse.lsp4j.debug.VariablesResponse;
import org.eclipse.lsp4j.debug.Variable;
import org.eclipse.lsp4j.debug.launch.DSPLauncher;
import org.eclipse.lsp4j.debug.services.IDebugProtocolClient;
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer;
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode;

final class DapTwin implements AutoCloseable {

    private final Mode mode;
    private final ServerSocket listener;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final List<Connection> connections = new CopyOnWriteArrayList<>();
    private final AtomicInteger connectionSequence = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final CountDownLatch firstConnection = new CountDownLatch(1);
    private volatile List<Integer> breakpointLines = List.of();
    private final List<String> executionActions = new CopyOnWriteArrayList<>();
    private final AtomicInteger stackTraceCalls = new AtomicInteger();
    private final List<Integer> stepInTargetIds = new CopyOnWriteArrayList<>();
    private final List<Integer> stepInTargetFrames = new CopyOnWriteArrayList<>();
    private volatile boolean columnsStartAt1;
    private final List<String> evaluations = new CopyOnWriteArrayList<>();
    private final List<String> evaluationContexts = new CopyOnWriteArrayList<>();
    private final AtomicInteger counter = new AtomicInteger();
    private final List<String> assignments = new CopyOnWriteArrayList<>();
    private volatile String answerValue = "42";
    private volatile List<String> breakpointConditions = List.of();
    private volatile List<String> breakpointLogMessages = List.of();
    private volatile List<String> breakpointHitConditions = List.of();
    private final List<ExceptionRequest> exceptionRequests = new CopyOnWriteArrayList<>();
    private final CountDownLatch initializeRequested = new CountDownLatch(1);
    private final CompletableFuture<Void> initializeReleased = new CompletableFuture<>();

    DapTwin(Mode mode) throws IOException {
        this.mode = mode;
        listener = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        executor.submit(this::accept);
    }

    int port() {
        return listener.getLocalPort();
    }

    void drop() {
        connections.forEach(Connection::close);
    }

    List<Integer> breakpointLines() {
        return breakpointLines;
    }

    List<String> executionActions() { return List.copyOf(executionActions); }
    List<Integer> stepInTargetIds() { return List.copyOf(stepInTargetIds); }
    List<Integer> stepInTargetFrames() { return List.copyOf(stepInTargetFrames); }
    boolean columnsStartAt1() { return columnsStartAt1; }
    List<String> evaluations() { return List.copyOf(evaluations); }
    List<String> evaluationContexts() { return List.copyOf(evaluationContexts); }
    List<String> breakpointConditions() { return breakpointConditions; }
    List<String> assignments() { return List.copyOf(assignments); }
    List<String> breakpointLogMessages() { return breakpointLogMessages; }
    List<String> breakpointHitConditions() { return breakpointHitConditions; }
    List<ExceptionRequest> exceptionRequests() { return List.copyOf(exceptionRequests); }

    void awaitInitializeRequest() {
        try {
            if (!initializeRequested.await(2, TimeUnit.SECONDS)) {
                throw new AssertionError("DAP client did not send initialize");
            }
        } catch (InterruptedException interrupted) {
            java.lang.Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for DAP initialize", interrupted);
        }
    }

    void releaseInitialize() { initializeReleased.complete(null); }
    int stackTraceCalls() { return stackTraceCalls.get(); }
    void releaseStaleStackTrace() { connections.forEach(Connection::releaseStaleStackTrace); }

    Connection connection() {
        try {
            if (!firstConnection.await(2, TimeUnit.SECONDS)) {
                throw new AssertionError("DAP client did not connect");
            }
        } catch (InterruptedException interrupted) {
            throw new AssertionError("Interrupted waiting for DAP client connection", interrupted);
        }
        return connections.getFirst();
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                Connection connection = new Connection(socket, connectionSequence.incrementAndGet());
                connections.add(connection);
                firstConnection.countDown();
                executor.submit(connection::serve);
            } catch (IOException failure) {
                if (!listener.isClosed()) {
                    throw new IllegalStateException(failure);
                }
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            listener.close();
        } catch (IOException ignored) {
        }
        connections.forEach(Connection::close);
        executor.shutdownNow();
    }

    enum Mode {
        NORMAL,
        STEP_TARGETS,
        WAIT_FOR_CONFIGURATION_DONE,
        TERMINATE_DURING_ATTACH,
        FAIL_ONCE_THEN_INITIALIZED,
        BLOCK_DISCONNECT,
        NEVER_ATTACH,
        UNSUPPORTED,
        MALFORMED,
        REJECT_BREAKPOINT,
        REJECT_SECOND_SESSION,
        RESOLVE_BREAKPOINT,
        ACK_BEFORE_EVENT,
        UNSUPPORTED_PAUSE,
        PAUSE_NO_EVENT,
        STALE_STACK_TRACE,
        UNSUPPORTED_CONDITIONS,
        UNSUPPORTED_LOGPOINTS_AND_HIT_COUNTS,
        EVALUATE_UNSUPPORTED,
        EVALUATE_NO_RESPONSE,
        EVALUATE_HOLD,
        SET_VARIABLE_UNSUPPORTED,
        SET_VARIABLE_HOLD,
        EXCEPTIONS,
        EXCEPTIONS_UNCAUGHT_ONLY,
        EXCEPTIONS_WITHOUT_INFO,
        HOLD_INITIALIZE
    }

    record ExceptionRequest(List<String> filters, boolean afterConfigurationDone) { }

    private boolean stopsOnException() {
        return mode == Mode.EXCEPTIONS || mode == Mode.EXCEPTIONS_WITHOUT_INFO;
    }

    private boolean advertisesCaughtFilter() {
        return mode == Mode.EXCEPTIONS || mode == Mode.EXCEPTIONS_WITHOUT_INFO || mode == Mode.HOLD_INITIALIZE;
    }

    private boolean advertisesExceptionFilters() {
        return advertisesCaughtFilter() || mode == Mode.EXCEPTIONS_UNCAUGHT_ONLY;
    }

    private static ExceptionBreakpointsFilter filter(String name) {
        ExceptionBreakpointsFilter filter = new ExceptionBreakpointsFilter();
        filter.setFilter(name);
        filter.setLabel(name);
        return filter;
    }

    static EvaluateResponse evaluateResponse(String result, String type) {
        EvaluateResponse response = new EvaluateResponse();
        response.setResult(result);
        response.setType(type);
        response.setVariablesReference(0);
        return response;
    }

    static SetVariableResponse setVariableResponse(String value, String type) {
        SetVariableResponse response = new SetVariableResponse();
        response.setValue(value);
        response.setType(type);
        response.setVariablesReference(0);
        return response;
    }

    static boolean malformedCondition(String condition) {
        if (condition == null || condition.isBlank()) {
            return false;
        }
        long open = condition.chars().filter(character -> character == '(').count();
        long close = condition.chars().filter(character -> character == ')').count();
        String trimmed = condition.strip();
        return open != close || List.of("&&", "||", "==", "!=", "+", "-", ".").stream().anyMatch(trimmed::endsWith);
    }

    static boolean malformedLogMessage(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        return message.chars().filter(character -> character == '{').count()
                != message.chars().filter(character -> character == '}').count();
    }

    final class Connection {

        private final Socket socket;
        private final int connectionNumber;
        private final TwinServer server = new TwinServer();
        private final AtomicInteger attachCalls = new AtomicInteger();
        private volatile CompletableFuture<Void> pendingAttach;
        private volatile IDebugProtocolClient client;
        private volatile boolean configurationDone;
        private volatile boolean initializedSent;
        private volatile boolean terminateDebuggee;
        private final CountDownLatch disconnectReceived = new CountDownLatch(1);
        private volatile String hostName;
        private volatile Integer targetPort;
        private volatile CompletableFuture<StackTraceResponse> staleStackTrace;
        private volatile Runnable delayedExecutionEvent;
        private volatile CompletableFuture<EvaluateResponse> heldEvaluation;
        private volatile CompletableFuture<SetVariableResponse> heldAssignment;

        private Connection(Socket socket, int connectionNumber) {
            this.socket = socket;
            this.connectionNumber = connectionNumber;
        }

        private void serve() {
            if (mode == Mode.MALFORMED) {
                try {
                    OutputStream output = socket.getOutputStream();
                    output.write("Content-Length: 7\r\n\r\ninvalid".getBytes(StandardCharsets.UTF_8));
                    output.flush();
                } catch (IOException ignored) {
                } finally {
                    close();
                }
                return;
            }
            try {
                var launcher = DSPLauncher.createServerLauncher(server, socket.getInputStream(), socket.getOutputStream(),
                        executor, endpoint -> endpoint);
                client = launcher.getRemoteProxy();
                launcher.startListening().get();
            } catch (Exception ignored) {
            } finally {
                close();
            }
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }

        boolean configurationDone() {
            return configurationDone;
        }

        boolean initializedSent() {
            return initializedSent;
        }

        String hostName() {
            return hostName;
        }

        Integer targetPort() {
            return targetPort;
        }

        int attachCalls() {
            return attachCalls.get();
        }

        boolean staleStackTracePending() { return staleStackTrace != null; }
        boolean delayedExecutionEventPending() { return delayedExecutionEvent != null; }

        boolean terminateDebuggee() {
            return terminateDebuggee;
        }

        boolean awaitDisconnect(long timeout, TimeUnit unit) throws InterruptedException {
            return disconnectReceived.await(timeout, unit);
        }

        void outputBurst(int count) {
            IDebugProtocolClient remote = client;
            for (int index = 0; index < count; index++) {
                OutputEventArguments event = new OutputEventArguments();
                event.setOutput("line " + index);
                remote.output(event);
            }
        }

        void logpointOutput(String path, int line, String text) {
            OutputEventArguments event = new OutputEventArguments();
            Source source = new Source();
            source.setPath(path);
            event.setSource(source);
            event.setLine(line);
            event.setOutput(text);
            client.output(event);
        }

        void plainOutput(String text) {
            OutputEventArguments event = new OutputEventArguments();
            event.setOutput(text);
            client.output(event);
        }

        void stopAgain() { server.stopAtBreakpoint(); }
        void releaseStaleStackTrace() {
            CompletableFuture<StackTraceResponse> pending = staleStackTrace;
            if (pending != null) pending.complete(server.stackTraceResponse(12));
        }
        void releaseHeldEvaluation() {
            CompletableFuture<EvaluateResponse> held = heldEvaluation;
            if (held != null) held.complete(evaluateResponse("42", "int"));
        }
        void releaseHeldAssignment() {
            CompletableFuture<SetVariableResponse> held = heldAssignment;
            if (held != null) held.complete(setVariableResponse("7", "int"));
        }
        void releaseDelayedExecutionEvent() {
            Runnable event = delayedExecutionEvent;
            if (event != null) event.run();
        }

        private final class TwinServer implements IDebugProtocolServer {

            @Override
            public CompletableFuture<Capabilities> initialize(InitializeRequestArguments arguments) {
                columnsStartAt1 = Boolean.TRUE.equals(arguments.getColumnsStartAt1());
                Capabilities capabilities = new Capabilities();
                capabilities.setSupportsStepInTargetsRequest(mode == Mode.STEP_TARGETS);
                capabilities.setSupportsConfigurationDoneRequest(mode != Mode.UNSUPPORTED);
                capabilities.setSupportsConditionalBreakpoints(mode != Mode.UNSUPPORTED_CONDITIONS);
                capabilities.setSupportsSetVariable(mode != Mode.SET_VARIABLE_UNSUPPORTED);
                capabilities.setSupportsLogPoints(mode != Mode.UNSUPPORTED_LOGPOINTS_AND_HIT_COUNTS);
                capabilities.setSupportsHitConditionalBreakpoints(mode != Mode.UNSUPPORTED_LOGPOINTS_AND_HIT_COUNTS);
                if (advertisesExceptionFilters()) {
                    capabilities.setExceptionBreakpointFilters(advertisesCaughtFilter()
                            ? new ExceptionBreakpointsFilter[] { filter("uncaught"), filter("caught") }
                            : new ExceptionBreakpointsFilter[] { filter("uncaught") });
                }
                capabilities.setSupportsExceptionInfoRequest(mode == Mode.EXCEPTIONS);
                if (mode == Mode.HOLD_INITIALIZE) {
                    initializeRequested.countDown();
                    return initializeReleased.thenApply(ignored -> capabilities);
                }
                return CompletableFuture.completedFuture(capabilities);
            }

            @Override
            public CompletableFuture<Void> attach(Map<String, Object> arguments) {
                int attempt = attachCalls.incrementAndGet();
                hostName = String.valueOf(arguments.get("hostName"));
                Object port = arguments.get("port");
                targetPort = port instanceof Number number ? number.intValue() : null;
                if (mode == Mode.FAIL_ONCE_THEN_INITIALIZED && attempt == 1) {
                    return CompletableFuture.failedFuture(new IOException("JDWP listener is not ready"));
                }
                if (mode == Mode.NEVER_ATTACH) {
                    pendingAttach = new CompletableFuture<>();
                    return pendingAttach;
                }
                if (mode == Mode.WAIT_FOR_CONFIGURATION_DONE || mode == Mode.TERMINATE_DURING_ATTACH) {
                    pendingAttach = new CompletableFuture<>();
                    if (mode == Mode.TERMINATE_DURING_ATTACH) {
                        TerminatedEventArguments terminated = new TerminatedEventArguments();
                        client.terminated(terminated);
                    }
                    sendInitialized();
                    return pendingAttach;
                }
                sendInitialized();
                stopAtBreakpoint();
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Void> configurationDone(ConfigurationDoneArguments arguments) {
                if (!initializedSent) {
                    return CompletableFuture.failedFuture(
                            new IllegalStateException("configurationDone arrived before initialized"));
                }
                configurationDone = true;
                CompletableFuture<Void> pending = pendingAttach;
                if (pending != null && (mode == Mode.WAIT_FOR_CONFIGURATION_DONE
                        || mode == Mode.TERMINATE_DURING_ATTACH)) {
                    stopAtBreakpoint();
                    pending.complete(null);
                }
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<ThreadsResponse> threads() {
                Thread thread = new Thread();
                thread.setId(1);
                thread.setName("main");
                ThreadsResponse response = new ThreadsResponse();
                response.setThreads(new Thread[] { thread });
                return CompletableFuture.completedFuture(response);
            }

            @Override public CompletableFuture<StackTraceResponse> stackTrace(StackTraceArguments arguments) {
                int request = stackTraceCalls.incrementAndGet();
                if (mode == Mode.STALE_STACK_TRACE && request == 1) {
                    staleStackTrace = new CompletableFuture<>();
                    return staleStackTrace;
                }
                return CompletableFuture.completedFuture(stackTraceResponse(
                        mode == Mode.STALE_STACK_TRACE && request > 1 ? 20 : 12));
            }

            @Override public CompletableFuture<ScopesResponse> scopes(ScopesArguments arguments) {
                Scope scope = new Scope(); scope.setName("Locals"); scope.setVariablesReference(22);
                ScopesResponse response = new ScopesResponse(); response.setScopes(new Scope[] { scope });
                return CompletableFuture.completedFuture(response);
            }

            @Override public CompletableFuture<VariablesResponse> variables(VariablesArguments arguments) {
                Variable variable = new Variable(); variable.setName("answer"); variable.setValue(answerValue);
                variable.setType("int"); variable.setVariablesReference(0);
                VariablesResponse response = new VariablesResponse(); response.setVariables(new Variable[] { variable });
                return CompletableFuture.completedFuture(response);
            }

            @Override public CompletableFuture<SetVariableResponse> setVariable(SetVariableArguments arguments) {
                assignments.add(arguments.getVariablesReference() + ":" + arguments.getName() + "="
                        + arguments.getValue());
                if (mode == Mode.SET_VARIABLE_HOLD) {
                    heldAssignment = new CompletableFuture<>();
                    return heldAssignment;
                }
                if (!arguments.getValue().matches("-?\\d+")) {
                    return CompletableFuture.failedFuture(new ResponseErrorException(new ResponseError(
                            ResponseErrorCode.InternalError, "Type mismatch: cannot convert " + arguments.getValue()
                                    + " to int", null)));
                }
                answerValue = arguments.getValue();
                return CompletableFuture.completedFuture(setVariableResponse(answerValue, "int"));
            }

            private StackTraceResponse stackTraceResponse(int line) {
                StackFrame frame = new StackFrame();
                frame.setId(1);
                frame.setName("main");
                frame.setLine(line);
                frame.setColumn(3);
                Source source = new Source();
                source.setPath("/project/Main.java");
                frame.setSource(source);
                StackTraceResponse response = new StackTraceResponse();
                response.setStackFrames(new StackFrame[] { frame });
                return response;
            }

            @Override public CompletableFuture<ContinueResponse> continue_(ContinueArguments arguments) {
                executionActions.add("resume");
                client.continued(new ContinuedEventArguments());
                return CompletableFuture.completedFuture(new ContinueResponse());
            }

            @Override public CompletableFuture<Void> pause(PauseArguments arguments) {
                executionActions.add("pause");
                if (mode == Mode.UNSUPPORTED_PAUSE) {
                    return CompletableFuture.failedFuture(new ResponseErrorException(new ResponseError(
                            ResponseErrorCode.MethodNotFound, "Pause request is not supported by this adapter", null)));
                }
                if (mode == Mode.PAUSE_NO_EVENT) return CompletableFuture.completedFuture(null);
                stopAtBreakpoint();
                return CompletableFuture.completedFuture(null);
            }

            @Override public CompletableFuture<EvaluateResponse> evaluate(EvaluateArguments arguments) {
                String expression = arguments.getExpression();
                evaluations.add(expression);
                evaluationContexts.add(arguments.getContext());
                if (mode == Mode.EVALUATE_UNSUPPORTED) {
                    return CompletableFuture.failedFuture(new ResponseErrorException(new ResponseError(
                            ResponseErrorCode.MethodNotFound, "Evaluate request is not supported", null)));
                }
                if (mode == Mode.EVALUATE_NO_RESPONSE) {
                    return new CompletableFuture<>();
                }
                if (mode == Mode.EVALUATE_HOLD) {
                    heldEvaluation = new CompletableFuture<>();
                    return heldEvaluation;
                }
                if (expression.startsWith("missing")) {
                    return CompletableFuture.failedFuture(new ResponseErrorException(new ResponseError(
                            ResponseErrorCode.InternalError, "Cannot find symbol: " + expression, null)));
                }
                if ("counter++".equals(expression)) {
                    return CompletableFuture.completedFuture(evaluateResponse(
                            String.valueOf(counter.getAndIncrement()), "int"));
                }
                if ("counter".equals(expression)) {
                    return CompletableFuture.completedFuture(evaluateResponse(String.valueOf(counter.get()), "int"));
                }
                if ("large".equals(expression)) {
                    return CompletableFuture.completedFuture(evaluateResponse("x".repeat(2500), "String"));
                }
                return CompletableFuture.completedFuture(evaluateResponse("42", "int"));
            }

            @Override public CompletableFuture<Void> next(NextArguments arguments) {
                executionActions.add("stepOver");
                if (mode == Mode.ACK_BEFORE_EVENT) {
                    delayedExecutionEvent = this::sendContinuedAndStopped;
                    return CompletableFuture.completedFuture(null);
                }
                sendContinuedAndStopped();
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<StepInTargetsResponse> stepInTargets(StepInTargetsArguments arguments) {
                stepInTargetFrames.add(arguments.getFrameId());
                StepInTargetsResponse response = new StepInTargetsResponse();
                response.setTargets(new StepInTarget[] { target(7, "trim()", 12, 30, 40),
                        target(9, "save()", 12, 9, 41) });
                return CompletableFuture.completedFuture(response);
            }

            private StepInTarget target(int id, String label, int line, int column, int endColumn) {
                StepInTarget target = new StepInTarget();
                target.setId(id);
                target.setLabel(label);
                target.setLine(line);
                target.setColumn(column);
                target.setEndColumn(endColumn);
                return target;
            }

            @Override public CompletableFuture<Void> stepIn(StepInArguments arguments) {
                executionActions.add("stepInto");
                if (arguments.getTargetId() != null) stepInTargetIds.add(arguments.getTargetId());
                sendContinuedAndStopped();
                return CompletableFuture.completedFuture(null);
            }

            @Override public CompletableFuture<Void> stepOut(StepOutArguments arguments) {
                executionActions.add("stepOut");
                sendContinuedAndStopped();
                return CompletableFuture.completedFuture(null);
            }

            private void sendContinuedAndStopped() {
                IDebugProtocolClient remote = client;
                remote.continued(new ContinuedEventArguments());
                stopAtBreakpoint();
            }

            @Override
            public CompletableFuture<SetBreakpointsResponse> setBreakpoints(SetBreakpointsArguments arguments) {
                List<SourceBreakpoint> requested = arguments.getBreakpoints() == null ? List.of()
                        : List.of(arguments.getBreakpoints());
                breakpointLines = requested.stream().map(SourceBreakpoint::getLine).toList();
                breakpointConditions = requested.stream()
                        .map(sourceBreakpoint -> sourceBreakpoint.getCondition() == null ? "" : sourceBreakpoint.getCondition())
                        .toList();
                breakpointLogMessages = requested.stream()
                        .map(sourceBreakpoint -> sourceBreakpoint.getLogMessage() == null ? "" : sourceBreakpoint.getLogMessage())
                        .toList();
                breakpointHitConditions = requested.stream()
                        .map(sourceBreakpoint -> sourceBreakpoint.getHitCondition() == null ? "" : sourceBreakpoint.getHitCondition())
                        .toList();
                SetBreakpointsResponse response = new SetBreakpointsResponse();
                response.setBreakpoints(requested.stream().map(sourceBreakpoint -> {
                    Breakpoint breakpoint = new Breakpoint();
                    breakpoint.setLine(sourceBreakpoint.getLine());
                    boolean malformedLog = malformedLogMessage(sourceBreakpoint.getLogMessage());
                    boolean malformed = malformedCondition(sourceBreakpoint.getCondition()) || malformedLog;
                    boolean verified = (mode != Mode.REJECT_BREAKPOINT || sourceBreakpoint.getLine() != 4)
                            && (mode != Mode.REJECT_SECOND_SESSION || connectionNumber != 2) && !malformed;
                    breakpoint.setVerified(verified);
                    if (mode == Mode.RESOLVE_BREAKPOINT) {
                        breakpoint.setLine(sourceBreakpoint.getLine() + 1);
                        Source resolved = new Source();
                        resolved.setPath("/mapped/Main.java");
                        breakpoint.setSource(resolved);
                    }
                    if (malformedLog) {
                        breakpoint.setMessage("Malformed log message expression");
                    } else if (malformed) {
                        breakpoint.setMessage("Malformed breakpoint condition");
                    } else if (!verified) {
                        breakpoint.setMessage("Source line is not executable");
                    }
                    return breakpoint;
                }).toArray(Breakpoint[]::new));
                return CompletableFuture.completedFuture(response);
            }

            @Override
            public CompletableFuture<SetExceptionBreakpointsResponse> setExceptionBreakpoints(
                    SetExceptionBreakpointsArguments arguments) {
                exceptionRequests.add(new ExceptionRequest(List.of(arguments.getFilters()), configurationDone));
                return CompletableFuture.completedFuture(new SetExceptionBreakpointsResponse());
            }

            @Override
            public CompletableFuture<ExceptionInfoResponse> exceptionInfo(ExceptionInfoArguments arguments) {
                ExceptionDetails details = new ExceptionDetails();
                details.setFullTypeName("java.lang.IllegalStateException");
                details.setMessage("boom");
                ExceptionInfoResponse response = new ExceptionInfoResponse();
                response.setExceptionId("java.lang.IllegalStateException");
                response.setDescription("boom");
                response.setDetails(details);
                return CompletableFuture.completedFuture(response);
            }

            @Override
            public CompletableFuture<Void> disconnect(DisconnectArguments arguments) {
                terminateDebuggee = Boolean.TRUE.equals(arguments.getTerminateDebuggee());
                disconnectReceived.countDown();
                if (mode == Mode.BLOCK_DISCONNECT) {
                    return new CompletableFuture<>();
                }
                return CompletableFuture.completedFuture(null);
            }

            private void stopAtBreakpoint() {
                IDebugProtocolClient remote = client;
                if (remote != null) {
                    StoppedEventArguments stopped = new StoppedEventArguments();
                    stopped.setReason(stopsOnException() ? "exception" : "breakpoint");
                    if (mode == Mode.EXCEPTIONS_WITHOUT_INFO) {
                        stopped.setDescription("java.lang.IllegalStateException: boom");
                    }
                    stopped.setThreadId(1);
                    remote.stopped(stopped);
                }
            }

            private void sendInitialized() {
                initializedSent = true;
                client.initialized();
            }
        }
    }
}
