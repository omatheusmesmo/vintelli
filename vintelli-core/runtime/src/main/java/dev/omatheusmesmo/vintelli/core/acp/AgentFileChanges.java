package dev.omatheusmesmo.vintelli.core.acp;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The in-memory journal of the files one ACP session wrote through {@link AcpWorkspace}. The first write of
 * a file keeps the content it had before, and later writes only move the agent's content, the tool call and
 * the turn forward. It holds no file handles and does no I/O: the workspace reads and writes the disk, and it
 * is the only caller, so every method runs under the workspace lock.
 */
final class AgentFileChanges {

    private final Map<Path, Entry> entries = new LinkedHashMap<>();
    private final Map<Path, ToolCallRef> toolCalls = new HashMap<>();
    private int turn;

    /** One tracked file: its snapshot, the content the agent wrote last and the latest tool call and turn. */
    record Entry(Path file, boolean existedBefore, String snapshot, boolean restorable, String written,
            String toolCallId, String toolTitle, int turn) {
    }

    private record ToolCallRef(String id, String title) {
    }

    /** Starts a turn; the tool calls announced in the previous turn no longer link writes to their cards. */
    void beginTurn() {
        turn++;
        toolCalls.clear();
    }

    void noteToolCall(Path file, String toolCallId, String title) {
        ToolCallRef earlier = toolCalls.get(file);
        boolean titled = title != null && !title.isBlank();
        String kept = titled || earlier == null ? (title == null ? "" : title) : earlier.title();
        toolCalls.put(file, new ToolCallRef(toolCallId == null ? "" : toolCallId, kept));
    }

    /**
     * Records one write. The snapshot matters only for the first write of a file: an empty optional there
     * means the content before the write could not be kept, so the change is listed but not restorable.
     */
    void recordWrite(Path file, boolean existed, Optional<String> snapshot, String written) {
        ToolCallRef tool = toolCalls.getOrDefault(file, new ToolCallRef("", ""));
        Entry earlier = entries.get(file);
        if (earlier == null) {
            entries.put(file, new Entry(file, existed, snapshot.orElse(""), snapshot.isPresent(), written,
                    tool.id(), tool.title(), turn));
        } else {
            entries.put(file, new Entry(file, earlier.existedBefore(), earlier.snapshot(), earlier.restorable(),
                    written, tool.id(), tool.title(), turn));
        }
    }

    Optional<Entry> find(Path file) {
        return Optional.ofNullable(entries.get(file));
    }

    List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    void forget(Path file) {
        entries.remove(file);
    }
}
