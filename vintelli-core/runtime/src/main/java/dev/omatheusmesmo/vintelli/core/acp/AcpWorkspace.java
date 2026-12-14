package dev.omatheusmesmo.vintelli.core.acp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;

/**
 * File access the client serves to an agent (fs/read_text_file and
 * fs/write_text_file), confined to the session root: relative paths resolve
 * against it, absolute paths must already lie inside it, and every path is
 * checked by its nearest existing ancestor so a symbolic link cannot leave
 * the root, including for files that do not exist yet.
 *
 * <p>Writes also journal what the agent changed ({@link AgentFileChanges}), so
 * the chat can list, keep and revert them. The change methods share one lock,
 * because the agent's write handler, the notification thread and the UI thread
 * all reach this workspace.
 *
 * <p>UNGUARDED probe handler: it exposes arbitrary file read and write
 * inside the session root to a foreign ACP agent with no permission gate, so
 * it must not be exposed outside the probe. The confinement check is lexical
 * and based on {@code toRealPath()} of the nearest existing ancestor; it is
 * not a security boundary and does not protect against a cooperating agent.
 */

public final class AcpWorkspace {

    private final Path root;
    private final AgentFileChanges changes = new AgentFileChanges();

    public AcpWorkspace(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public String read(String requested, Integer line, Integer limit) throws IOException {
        Path file = confine(requested);
        String content = Files.readString(file);
        if (line == null && limit == null) {
            return content;
        }
        List<String> lines = content.lines().toList();
        int from = line == null ? 0 : Math.max(0, Math.min(line - 1, lines.size()));
        int to = limit == null ? lines.size() : Math.min(lines.size(), from + Math.max(0, limit));
        return String.join("\n", lines.subList(from, to));
    }

    public synchronized void write(String requested, String content) throws IOException {
        Path file = confine(requested);
        boolean existed = Files.exists(file);
        Optional<String> snapshot;
        if (changes.find(file).isPresent()) {
            snapshot = Optional.empty();
        } else if (existed) {
            snapshot = readSnapshot(file);
        } else {
            snapshot = Optional.of("");
        }
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, content, StandardCharsets.UTF_8);
        changes.recordWrite(file, existed, snapshot, content);
    }

    /** Starts a new turn: the writes that follow are attributed to it. */
    public synchronized void beginTurn() {
        changes.beginTurn();
    }

    /** Remembers the tool call that announced an edit of {@code path}, so the next write of that file is linked to it. */
    public synchronized void noteToolCall(String path, String toolCallId, String title) {
        changes.noteToolCall(root.resolve(path).normalize(), toolCallId, title);
    }

    /**
     * The files the agent wrote in this session that are not kept or reverted. A file counts as edited by hand
     * unless it still holds the agent's content, and a file larger than the cap is always reported as edited,
     * because its content is not read back here.
     */
    public synchronized List<AcpChatPort.AgentFileChange> changes() {
        return changes.entries().stream().map(entry -> new AcpChatPort.AgentFileChange(entry.file().toString(),
                entry.existedBefore(), entry.snapshot(), entry.restorable(), entry.toolCallId(), entry.toolTitle(),
                entry.turn(), !unchangedSinceWrite(entry.file(), entry.written()))).toList();
    }

    /** Stops tracking the agent's writes to {@code requested}; the file keeps its content. */
    public synchronized void keep(String requested) {
        changes.forget(root.resolve(requested).normalize());
    }

    /**
     * Restores the content the agent's first write replaced, or removes the file when the agent created it.
     * A file changed after the agent's last write is left alone unless {@code confirmed} is true. A path outside
     * the session root, or any I/O failure, answers {@link AcpChatPort.RevertOutcome#FAILED}.
     */
    public synchronized AcpChatPort.RevertOutcome revert(String requested, boolean confirmed) {
        Path file;
        try {
            file = confine(requested);
        } catch (IOException | AcpAccessDeniedException unresolvable) {
            return AcpChatPort.RevertOutcome.FAILED;
        }
        Optional<AgentFileChanges.Entry> tracked = changes.find(file);
        if (tracked.isEmpty()) {
            return AcpChatPort.RevertOutcome.NOT_TRACKED;
        }
        AgentFileChanges.Entry entry = tracked.get();
        if (!entry.restorable()) {
            return AcpChatPort.RevertOutcome.NOT_RESTORABLE;
        }
        boolean editedByHand = !unchangedSinceWrite(file, entry.written());
        if (editedByHand && !confirmed) {
            return AcpChatPort.RevertOutcome.NEEDS_CONFIRMATION;
        }
        try {
            if (entry.existedBefore()) {
                Path parent = file.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(file, entry.snapshot(), StandardCharsets.UTF_8);
            } else {
                Files.deleteIfExists(file);
            }
        } catch (IOException failure) {
            return AcpChatPort.RevertOutcome.FAILED;
        }
        changes.forget(file);
        return AcpChatPort.RevertOutcome.REVERTED;
    }

    /** The content of an existing file, or empty when it is larger than the cap or cannot be read. */
    private static Optional<String> readSnapshot(Path file) {
        try {
            if (Files.size(file) > AcpChatPort.MAX_FILE_CHANGE_BYTES) {
                return Optional.empty();
            }
            return Optional.of(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * Whether the file still holds exactly {@code written}. The size is compared first, so a file that
     * differs, or one over the cap, is never read.
     */
    private static boolean unchangedSinceWrite(Path file, String written) {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            long size = Files.size(file);
            if (size > AcpChatPort.MAX_FILE_CHANGE_BYTES
                    || size != written.getBytes(StandardCharsets.UTF_8).length) {
                return false;
            }
            return Files.readString(file, StandardCharsets.UTF_8).equals(written);
        } catch (IOException unreadable) {
            return false;
        }
    }

    private Path confine(String requested) throws IOException {
        Path candidate = Path.of(requested);
        Path resolved = (candidate.isAbsolute() ? candidate : root.resolve(candidate)).normalize();
        if (!resolved.startsWith(root)) {
            throw new AcpAccessDeniedException("path is outside the session root: " + requested);
        }
        Path realRoot = Files.exists(root) ? root.toRealPath() : root;
        Path existing = resolved;
        while (!Files.exists(existing) && existing.getParent() != null && !existing.equals(root)) {
            existing = existing.getParent();
        }
        if (Files.exists(existing)) {
            if (!existing.toRealPath().startsWith(realRoot)) {
                throw new AcpAccessDeniedException("path resolves outside the session root: " + requested);
            }
        }
        if (Files.exists(resolved) && !resolved.toRealPath().startsWith(realRoot)) {
            throw new AcpAccessDeniedException("path resolves outside the session root: " + requested);
        }
        return resolved;
    }
}
