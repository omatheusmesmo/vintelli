package dev.omatheusmesmo.vintelli.core.acp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.AgentFileChange;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.RevertOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AcpWorkspaceChangesTest {

    @TempDir
    Path tempDir;

    @Test
    void theSnapshotIsTheContentBeforeTheFirstWriteWhileTheCountsFollowTheLatestWrite() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "before");
        AcpWorkspace workspace = new AcpWorkspace(root);

        workspace.write("a.txt", "agent-1");
        workspace.write("a.txt", "agent-2");

        List<AgentFileChange> changes = workspace.changes();
        assertEquals(1, changes.size());
        assertEquals("before", changes.getFirst().snapshot());
        assertTrue(changes.getFirst().existedBefore());
        assertTrue(changes.getFirst().restorable());
        assertFalse(changes.getFirst().editedByHand());
    }

    @Test
    void aWriteIsLinkedToTheToolCallThatAnnouncedItsPathAndToTheTurnItBelongsTo() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.beginTurn();
        workspace.noteToolCall(root.resolve("a.txt").toString(), "tool-7", "Edit a");

        workspace.write("a.txt", "agent");

        AgentFileChange change = workspace.changes().getFirst();
        assertEquals("tool-7", change.toolCallId());
        assertEquals("Edit a", change.toolTitle());
        assertEquals(1, change.turn());
        assertFalse(change.existedBefore());
    }

    @Test
    void revertOfAFileTheAgentCreatedRemovesIt() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("created.txt", "agent");

        assertEquals(RevertOutcome.REVERTED, workspace.revert("created.txt", false));

        assertFalse(Files.exists(root.resolve("created.txt")));
        assertTrue(workspace.changes().isEmpty());
    }

    @Test
    void revertAsksForConfirmationWhenTheFileChangedAfterTheAgentWrote() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "before");
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("a.txt", "agent");
        Files.writeString(root.resolve("a.txt"), "typed by the user");

        assertEquals(RevertOutcome.NEEDS_CONFIRMATION, workspace.revert("a.txt", false));
        assertEquals("typed by the user", Files.readString(root.resolve("a.txt")));
        assertTrue(workspace.changes().getFirst().editedByHand());

        assertEquals(RevertOutcome.REVERTED, workspace.revert("a.txt", true));
        assertEquals("before", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void revertRestoresTheSnapshotWithoutConfirmationWhenTheAgentWroteLast() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "before");
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("a.txt", "agent");

        assertEquals(RevertOutcome.REVERTED, workspace.revert("a.txt", false));
        assertEquals("before", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void keepStopsTrackingTheFileAndKeepsItsContent() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "before");
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("a.txt", "agent");

        workspace.keep("a.txt");

        assertTrue(workspace.changes().isEmpty());
        assertEquals(RevertOutcome.NOT_TRACKED, workspace.revert("a.txt", true));
        assertEquals("agent", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void aSnapshotLargerThanTheCapIsReportedAsNotRestorable() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("big.txt"), "x".repeat((int) AcpChatPort.MAX_FILE_CHANGE_BYTES + 1));
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("big.txt", "small");

        assertFalse(workspace.changes().getFirst().restorable());
        assertEquals(RevertOutcome.NOT_RESTORABLE, workspace.revert("big.txt", true));
        assertEquals("small", Files.readString(root.resolve("big.txt")));
    }

    @Test
    void aLaterWriteKeepsTheFirstSnapshotEvenWhenTheFileGrowsPastTheCap() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "before");
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("a.txt", "agent");
        workspace.write("a.txt", "x".repeat((int) AcpChatPort.MAX_FILE_CHANGE_BYTES + 1));

        AgentFileChange change = workspace.changes().getFirst();
        assertTrue(change.restorable());
        assertEquals("before", change.snapshot());
        assertEquals(RevertOutcome.REVERTED, workspace.revert("a.txt", true));
        assertEquals("before", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void aWriteInALaterTurnIsNotLinkedToAToolCardOfAnEarlierTurn() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.beginTurn();
        workspace.noteToolCall("a.txt", "tool-7", "Edit a");
        workspace.beginTurn();

        workspace.write("a.txt", "agent");

        assertEquals("", workspace.changes().getFirst().toolCallId());
    }

    @Test
    void aRevertOutsideTheRootFailsInsteadOfThrowing() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        AcpWorkspace workspace = new AcpWorkspace(root);

        assertEquals(RevertOutcome.FAILED, workspace.revert(tempDir.resolve("outside.txt").toString(), true));
    }

    @Test
    void aFileOverTheCapAfterTheAgentWroteIsEditedByHandAndAsksForConfirmation() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "before");
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("a.txt", "x".repeat((int) AcpChatPort.MAX_FILE_CHANGE_BYTES + 1));

        assertTrue(workspace.changes().getFirst().editedByHand());
        assertEquals(RevertOutcome.NEEDS_CONFIRMATION, workspace.revert("a.txt", false));
        assertEquals(RevertOutcome.REVERTED, workspace.revert("a.txt", true));
        assertEquals("before", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void aSnapshotWithMultiByteUtf8TextRoundTripsExactly() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        String original = "ação: é ñ 漢字\n";
        Files.writeString(root.resolve("notes.txt"), original, StandardCharsets.UTF_8);
        AcpWorkspace workspace = new AcpWorkspace(root);
        workspace.write("notes.txt", "agent");

        assertEquals(original, workspace.changes().getFirst().snapshot());
        assertEquals(RevertOutcome.REVERTED, workspace.revert("notes.txt", true));
        assertEquals(original, Files.readString(root.resolve("notes.txt"), StandardCharsets.UTF_8));
    }
}
