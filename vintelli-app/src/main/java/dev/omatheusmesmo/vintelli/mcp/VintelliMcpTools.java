package dev.omatheusmesmo.vintelli.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.vintelli.api.ShellDiffViewPort;
import dev.omatheusmesmo.vintelli.api.ShellHighlightPort;
import dev.omatheusmesmo.vintelli.api.ShellHighlightTarget;
import dev.omatheusmesmo.vintelli.api.ShellStateSnapshot;
import dev.omatheusmesmo.vintelli.api.ShellStateView;
import dev.omatheusmesmo.vintelli.api.ShellUnifiedDiff;
import dev.omatheusmesmo.vintelli.api.acp.AcpSessionIdsView;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolCallException;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.Map;

/**
 * MCP tools that expose and drive the TUI shell for external agents. Reads go
 * through the read-only {@link ShellStateView} port, pushes go through the
 * {@link ShellHighlightPort} and {@link ShellDiffViewPort} ports the shell
 * implements, so no TamboUI type reaches this surface.
 *
 * <p>{@code agentSessionIds} is always empty until the ACP client reports
 * real sessions (see issue #6); its wiring behind the state port is tracked
 * separately.
 */
@Singleton
public final class VintelliMcpTools {

    private final ShellStateView shellStateView;
    private final AcpSessionIdsView acpSessionIdsView;
    private final ShellHighlightPort highlightPort;
    private final ShellDiffViewPort diffViewPort;
    private final ObjectMapper jsonMapper;

    @Inject
    public VintelliMcpTools(ShellStateView shellStateView,
                            AcpSessionIdsView acpSessionIdsView,
                            ShellHighlightPort highlightPort,
                            ShellDiffViewPort diffViewPort,
                            ObjectMapper jsonMapper) {
        this.shellStateView = shellStateView;
        this.acpSessionIdsView = acpSessionIdsView;
        this.highlightPort = highlightPort;
        this.diffViewPort = diffViewPort;
        this.jsonMapper = jsonMapper;
    }

    @Tool(description = "Returns the current Vintelli TUI shell selection and opaque IDs of connected ACP agent sessions as JSON.")
    public String vintelli_state() {
        ShellStateSnapshot snapshot = shellStateView.snapshot();
        return json(Map.of(
                "selectedToolWindowId", snapshot.selectedToolWindowId(),
                "selectedFile", snapshot.selectedFile(),
                "agentSessionIds", acpSessionIdsView.activeSessionIds()));
    }

    @Tool(description = "Opens a file in the Vintelli TUI editor with the caret on a line, so the human sees which source location the calling agent is working on. The file must be a relative path inside the project root and the line a 1-based line number.")
    public String vintelli_highlight(
            @ToolArg(name = "file", description = "Path of the file to highlight, relative to the project root", required = true) String file,
            @ToolArg(name = "line", description = "1-based line number inside the file", required = true) int line) {
        ShellHighlightTarget target = toTargetOrToolError(file, line);
        highlightPort.highlight(target);
        return json(Map.of(
                "status", "highlighted",
                "file", target.file(),
                "line", target.line()));
    }

    @Tool(description = "Opens a unified diff in a diff tab of the Vintelli TUI editor so the human can review a change an agent proposes. The diff text is capped at 256 KiB and control characters are stripped before rendering.")
    public String vintelli_diff_view(
            @ToolArg(name = "title", description = "Short label shown above the diff, for example the file or patch name", required = true) String title,
            @ToolArg(name = "diff", description = "Full unified diff text to show in the diff tab", required = true) String diff) {
        ShellUnifiedDiff unifiedDiff = toDiffOrToolError(title, diff);
        diffViewPort.show(unifiedDiff);
        return json(Map.of(
                "status", "diff-shown",
                "title", unifiedDiff.title()));
    }

    private static ShellHighlightTarget toTargetOrToolError(String file, int line) {
        try {
            return new ShellHighlightTarget(file, line);
        } catch (RuntimeException e) {
            throw new ToolCallException(message(e));
        }
    }

    private static ShellUnifiedDiff toDiffOrToolError(String title, String diff) {
        try {
            return new ShellUnifiedDiff(title, diff);
        } catch (RuntimeException e) {
            throw new ToolCallException(message(e));
        }
    }

    private static String message(RuntimeException e) {
        return e.getMessage() == null ? "invalid arguments" : e.getMessage();
    }

    private String json(Map<String, Object> payload) {
        try {
            return jsonMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new ToolCallException("failed to serialize the tool result", e);
        }
    }
}
