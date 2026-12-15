package dev.omatheusmesmo.vintelli.acp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
@WithTestResource(AuthRequiredAcpAgentResource.class)
class AcpChatServiceLoginNeededTest {

    @Inject
    AcpChatService chat;

    @Test
    void anAgentThatAnswersAuthenticationRequiredIsMarkedLoginNeeded() {
        assertThrows(RuntimeException.class,
                () -> chat.openSession("opencode", update -> { }, request -> AcpChatPort.PermissionChoice.cancel()));

        AcpChatPort.Agent agent = chat.agents().stream().filter(entry -> entry.id().equals("opencode")).findFirst().orElseThrow();
        assertFalse(agent.available());
        assertEquals(AcpChatPort.Unavailability.LOGIN_NEEDED, agent.unavailability());
        assertTrue(agent.reason().contains("Authentication required"), agent.reason());
    }
}
