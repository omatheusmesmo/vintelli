package dev.omatheusmesmo.vintelli.acp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.ContextAttachment;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
@WithTestResource(EchoAcpAgentEmbeddedContextResource.class)
class AcpChatServiceEmbeddedContextTest {

    @Inject
    AcpChatService chat;

    @Test
    void embeddedContextSendsTheSelectionAndTheWholeFileAsEmbeddedResources() {
        List<AcpChatPort.Update> updates = new CopyOnWriteArrayList<>();
        String session = chat.openSession(updates::add, request -> AcpChatPort.PermissionChoice.cancel());
        try {
            updates.clear();
            chat.prompt(session, "attachments", List.of(
                    ContextAttachment.lines(Path.of("src/Main.java"), 2, 3, "beta\ngamma"),
                    ContextAttachment.wholeFile(Path.of("notes.txt"), "whole text")));
            assertEquals(List.of(
                    new AcpChatPort.Message("result:blocks=resource:" + uri("src/Main.java") + "#L2-3=beta\\ngamma"
                            + " | resource:" + uri("notes.txt") + "=whole text"),
                    new AcpChatPort.TurnStopped("end_turn")),
                    updates);
        } finally {
            chat.close(session);
        }
    }

    @Test
    void anAttachmentWithoutTextIsReadFromDiskWhenItIsEmbedded() {
        List<AcpChatPort.Update> updates = new CopyOnWriteArrayList<>();
        String session = chat.openSession(updates::add, request -> AcpChatPort.PermissionChoice.cancel());
        try {
            updates.clear();
            chat.prompt(session, "attachments", List.of(ContextAttachment.wholeFile(Path.of("pom.xml"), null)));
            String reply = ((AcpChatPort.Message) updates.get(0)).text();
            assertTrue(reply.startsWith("result:blocks=resource:" + uri("pom.xml") + "="), reply);
            assertTrue(reply.contains("<project"), reply);
        } finally {
            chat.close(session);
        }
    }

    private static String uri(String relative) {
        return Path.of("").toAbsolutePath().normalize().resolve(relative).toUri().toString();
    }
}
