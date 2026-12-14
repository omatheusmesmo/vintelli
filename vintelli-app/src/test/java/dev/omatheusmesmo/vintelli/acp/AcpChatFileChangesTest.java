package dev.omatheusmesmo.vintelli.acp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.AgentFileChange;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.RevertOutcome;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
@WithTestResource(AcpChatFileSystemAgentResource.class)
class AcpChatFileChangesTest {

    private static final String AGENT_CREATED = "agent-created";
    private static final String AGENT_NOTES = "agent-notes";

    @Inject
    AcpChatService chat;

    @Test
    void twoAgentWritesAreTrackedWithTheirSnapshotsAndTheirToolCall() throws Exception {
        Path root = AcpChatFileSystemAgentResource.projectRoot();
        String session = openSession();
        try {
            chat.prompt(session, "two-files:" + root);

            List<AgentFileChange> changes = chat.fileChanges(session);
            assertEquals(List.of(root.resolve("notes.txt").toString(), root.resolve("created.txt").toString()),
                    changes.stream().map(AgentFileChange::path).toList(), changes.toString());
            AgentFileChange notes = changes.get(0);
            assertTrue(notes.existedBefore());
            assertEquals(AcpChatFileSystemAgentResource.NOTES, notes.snapshot());
            assertTrue(notes.restorable());
            assertEquals("tool-two-files", notes.toolCallId());
            assertEquals("Rewrite notes", notes.toolTitle());
            assertEquals(1, notes.turn());
            assertFalse(notes.editedByHand());
            AgentFileChange created = changes.get(1);
            assertFalse(created.existedBefore());
            assertEquals("", created.snapshot());
            assertEquals(AGENT_NOTES, Files.readString(root.resolve("notes.txt")));
            assertEquals(AGENT_CREATED, Files.readString(root.resolve("created.txt")));
        } finally {
            revertAll(session);
            chat.close(session);
        }
    }

    @Test
    void revertOfAFileTheUserEditedAfterTheAgentAsksForConfirmationThenRestores() throws Exception {
        Path root = AcpChatFileSystemAgentResource.projectRoot();
        String session = openSession();
        try {
            chat.prompt(session, "two-files:" + root);
            Files.writeString(root.resolve("notes.txt"), "typed by the user");

            assertEquals(RevertOutcome.NEEDS_CONFIRMATION,
                    chat.revertFileChange(session, root.resolve("notes.txt").toString(), false));
            assertEquals("typed by the user", Files.readString(root.resolve("notes.txt")));
            assertTrue(chat.fileChanges(session).getFirst().editedByHand());

            assertEquals(RevertOutcome.REVERTED, chat.revertFileChange(session, root.resolve("notes.txt").toString(), true));
            assertEquals(AcpChatFileSystemAgentResource.NOTES, Files.readString(root.resolve("notes.txt")));
            assertEquals(List.of(root.resolve("created.txt").toString()),
                    chat.fileChanges(session).stream().map(AgentFileChange::path).toList());
        } finally {
            revertAll(session);
            chat.close(session);
        }
    }

    private String openSession() {
        return chat.openSession(AcpChatFileSystemAgentResource.AGENT_ID, update -> { },
                request -> AcpChatPort.PermissionChoice.cancel());
    }

    private void revertAll(String session) {
        for (AgentFileChange change : chat.fileChanges(session)) {
            chat.revertFileChange(session, change.path(), true);
        }
    }
}
