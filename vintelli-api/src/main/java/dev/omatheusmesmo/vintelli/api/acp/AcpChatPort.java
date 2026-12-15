package dev.omatheusmesmo.vintelli.api.acp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * TUI-facing ACP chat contract. It contains no SDK or terminal types so the
 * shell can render sessions without depending on the ACP transport module.
 */
public interface AcpChatPort {

    /**
     * The largest file, in bytes, whose content the chat keeps as a snapshot and compares on the UI thread.
     * A file over this size is listed without line counts and cannot be reverted.
     */
    long MAX_FILE_CHANGE_BYTES = 256L * 1024;

    /** Whether the configured ACP stdio agent can be started. */
    boolean isConfigured();

    /** Available agent choices, including a reason for choices that cannot start. */
    default List<Agent> agents() {
        return isConfigured() ? List.of(new Agent("configured", "Configured agent", true, "")) : List.of();
    }

    default String openSession(String agentId, Consumer<Update> updates,
            Function<PermissionRequest, PermissionChoice> permissionHandler) {
        if (!"configured".equals(agentId)) throw new IllegalArgumentException("Unknown ACP agent: " + agentId);
        return openSession(updates, permissionHandler);
    }

    record Agent(String id, String name, boolean available, String reason, Unavailability unavailability) {

        public Agent(String id, String name, boolean available, String reason) {
            this(id, name, available, reason, null);
        }
    }

    /** Why an agent cannot start. Null on an available agent or when the cause was not classified. */
    enum Unavailability { NOT_ON_PATH, DISABLED, LOGIN_NEEDED, HANDSHAKE_FAILED }

    /**
     * Lists the sessions the agent stored for the project. Fails with {@link UnsupportedAcpSessionException}
     * when the agent does not advertise session listing or session loading.
     */
    default List<SessionSummary> listSessions(String agentId) {
        throw new UnsupportedAcpSessionException("ACP session listing is not supported by this chat port");
    }

    /**
     * Reopens a session the agent stored. The replayed history reaches {@code updates} before this
     * returns. Fails with {@link UnsupportedAcpSessionException} when the agent does not advertise session loading.
     */
    default String loadSession(String agentId, String remoteSessionId, Consumer<Update> updates,
            Function<PermissionRequest, PermissionChoice> permissionHandler) {
        throw new UnsupportedAcpSessionException("ACP session loading is not supported by this chat port");
    }

    /** A stored session: its remote id, and the title and last activity the agent reported (empty when absent). */
    record SessionSummary(String remoteId, String title, String updatedAt) {
        public SessionSummary {
            remoteId = Objects.requireNonNullElse(remoteId, "");
            title = Objects.requireNonNullElse(title, "");
            updatedAt = Objects.requireNonNullElse(updatedAt, "");
        }
    }

    /** Starts and initializes one agent process and opens a remote session. */
    String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler);

    /** Sends one prompt. Implementations may block until the turn stops. */
    String prompt(String sessionId, String text);

    /**
     * Sends one prompt with the context the user attached to it. Ports without attachments accept only an
     * empty list, so an attachment is never dropped silently.
     */
    default String prompt(String sessionId, String text, List<ContextAttachment> attachments) {
        if (attachments.isEmpty()) {
            return prompt(sessionId, text);
        }
        throw new UnsupportedOperationException("ACP prompt attachments are not supported by this chat port");
    }

    /**
     * Context attached to a prompt: a whole file, or the lines {@code startLine} to {@code endLine} of it (both
     * one based, both zero for a whole file). {@code text} is the content to send, taken from the editor buffer;
     * null means the file is read from disk when the prompt is sent. A relative {@code file} is project relative.
     * The chat service rejects a file that resolves outside the project root when the prompt is sent.
     */
    record ContextAttachment(Path file, int startLine, int endLine, String text) {
        public ContextAttachment {
            Objects.requireNonNull(file, "file");
            boolean valid = startLine == 0 ? endLine == 0 : startLine > 0 && endLine >= startLine;
            if (!valid) {
                throw new IllegalArgumentException("invalid line range " + startLine + "-" + endLine);
            }
        }

        public static ContextAttachment wholeFile(Path file, String text) {
            return new ContextAttachment(file, 0, 0, text);
        }

        public static ContextAttachment lines(Path file, int startLine, int endLine, String text) {
            return new ContextAttachment(file, startLine, endLine, text);
        }

        public boolean whole() {
            return startLine == 0;
        }

        /** The file name, with the line range when the attachment is a selection. */
        public String label() {
            String name = file.getFileName() == null ? file.toString() : file.getFileName().toString();
            if (whole()) {
                return name;
            }
            return startLine == endLine ? name + ":" + startLine : name + ":" + startLine + "-" + endLine;
        }
    }

    /** Requests cancellation of an in-flight turn. */
    void cancel(String sessionId);

    /**
     * Asks the agent to switch the session to one of the modes it offered. The agent confirms the
     * switch with a {@link CurrentMode} update. Ports without session modes reject the call.
     */
    default void setMode(String sessionId, String modeId) {
        throw new UnsupportedOperationException("ACP session modes are not supported by this chat port");
    }

    /** Closes the remote session and its transport. */
    void close(String sessionId);

    /**
     * The files the agent wrote in the session and that the user has not kept or reverted yet, in the
     * order they were first written. Ports without file changes report none.
     */
    default List<AgentFileChange> fileChanges(String sessionId) {
        return List.of();
    }

    /** Stops tracking the agent's write to a file; the file keeps its content. */
    default void keepFileChange(String sessionId, String path) {
    }

    /**
     * Restores the content the file had before the agent's first write. When the file changed after the
     * agent's last write and {@code confirmed} is false, nothing is written and {@link RevertOutcome#NEEDS_CONFIRMATION}
     * answers, so the caller can ask the user first.
     */
    default RevertOutcome revertFileChange(String sessionId, String path, boolean confirmed) {
        return RevertOutcome.NOT_TRACKED;
    }

    /** The outcome of reverting one agent file change. */
    enum RevertOutcome { REVERTED, NEEDS_CONFIRMATION, NOT_RESTORABLE, NOT_TRACKED, FAILED }

    /**
     * One file the agent wrote. {@code snapshot} is the content before the agent's first write, empty when
     * the file did not exist; {@code restorable} is false when that content was too large to keep. The
     * tool call and turn are those of the latest write, and {@code editedByHand} tells whether the file
     * no longer holds what the agent wrote.
     */
    record AgentFileChange(String path, boolean existedBefore, String snapshot, boolean restorable,
            String toolCallId, String toolTitle, int turn, boolean editedByHand) {
        public AgentFileChange {
            path = Objects.requireNonNullElse(path, "");
            snapshot = Objects.requireNonNullElse(snapshot, "");
            toolCallId = Objects.requireNonNullElse(toolCallId, "");
            toolTitle = Objects.requireNonNullElse(toolTitle, "");
        }
    }

    sealed interface Update permits Message, Thought, Plan, UserMessage, ToolCall, TurnStopped, Failure,
            AvailableCommands, AvailableModes, CurrentMode {
    }

    /**
     * The agent's slash commands as they stand now. A newer list replaces the previous one, so the TUI
     * offers a single completion list per conversation.
     */
    record AvailableCommands(List<Command> commands) implements Update {
        public AvailableCommands {
            commands = commands == null ? List.of() : List.copyOf(commands);
        }
    }

    /** One slash command: its name without the slash, its description and the hint for its argument. */
    record Command(String name, String description, String inputHint) {
        public Command {
            name = Objects.requireNonNullElse(name, "");
            description = Objects.requireNonNullElse(description, "");
            inputHint = Objects.requireNonNullElse(inputHint, "");
        }
    }

    /** The session modes the agent offers, delivered when a session opens or loads. */
    record AvailableModes(List<Mode> modes) implements Update {
        public AvailableModes {
            modes = modes == null ? List.of() : List.copyOf(modes);
        }
    }

    /** One session mode: its id, its display name and its description. */
    record Mode(String id, String name, String description) {
        public Mode {
            id = Objects.requireNonNullElse(id, "");
            name = Objects.requireNonNullElse(name, id);
            description = Objects.requireNonNullElse(description, "");
        }
    }

    /** The id of the mode the session is in now, after the agent opened it or switched it. */
    record CurrentMode(String modeId) implements Update {
        public CurrentMode {
            modeId = Objects.requireNonNullElse(modeId, "");
        }
    }

    /** One streamed assistant markdown fragment. */
    record Message(String text) implements Update {
        public Message {
            text = Objects.requireNonNullElse(text, "");
        }
    }

    /** One streamed fragment of the agent's reasoning, shown collapsed by default. */
    record Thought(String text) implements Update {
        public Thought {
            text = Objects.requireNonNullElse(text, "");
        }
    }

    /**
     * The agent's task list as it stands now. A newer plan replaces the previous one, so the TUI
     * keeps a single checklist per conversation.
     */
    record Plan(List<PlanEntry> entries) implements Update {
        public Plan {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    /** One plan entry: its text, its ACP status (pending, in_progress, completed) and its ACP priority. */
    record PlanEntry(String content, String status, String priority) {
        public PlanEntry {
            content = Objects.requireNonNullElse(content, "");
            status = Objects.requireNonNullElse(status, "");
            priority = Objects.requireNonNullElse(priority, "");
        }
    }

    /** A user prompt the agent replayed from a loaded session; it renders like a typed prompt. */
    record UserMessage(String text) implements Update {
        public UserMessage {
            text = Objects.requireNonNullElse(text, "");
        }
    }

    /**
     * One ACP tool card; an optional unified diff is rendered inline. An update
     * for a known id carries only what changed, so a blank field keeps the
     * card's earlier value. The name falls back to the ACP tool kind.
     */
    record ToolCall(String id, String title, String name, String status, String diff) implements Update {
        public ToolCall {
            id = Objects.requireNonNullElse(id, "");
            title = Objects.requireNonNullElse(title, "");
            name = Objects.requireNonNullElse(name, "");
            status = Objects.requireNonNullElse(status, "");
            diff = Objects.requireNonNullElse(diff, "");
        }
    }

    /** The ACP stop reason for a completed or cancelled turn. */
    record TurnStopped(String reason) implements Update {
        public TurnStopped {
            reason = Objects.requireNonNullElse(reason, "unknown");
        }
    }

    /** A transport or protocol failure, surfaced in the session transcript. */
    record Failure(String message) implements Update {
        public Failure {
            message = Objects.requireNonNullElse(message, "ACP agent failed");
        }
    }

    /** User-facing permission question raised synchronously by an ACP agent. */
    record PermissionRequest(String id, String toolTitle, List<PermissionOption> options) {
        public PermissionRequest {
            id = Objects.requireNonNullElse(id, "");
            toolTitle = Objects.requireNonNullElse(toolTitle, "Agent requested permission");
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    record PermissionOption(String id, String label) {
        public PermissionOption {
            id = Objects.requireNonNullElse(id, "");
            label = Objects.requireNonNullElse(label, "Continue");
        }
    }

    /** Explicitly either selects one of the agent's options or declines it. */
    record PermissionChoice(String optionId, boolean cancelled) {
        public static PermissionChoice select(String optionId) {
            return new PermissionChoice(Objects.requireNonNull(optionId, "optionId"), false);
        }

        public static PermissionChoice cancel() {
            return new PermissionChoice("", true);
        }
    }
}
