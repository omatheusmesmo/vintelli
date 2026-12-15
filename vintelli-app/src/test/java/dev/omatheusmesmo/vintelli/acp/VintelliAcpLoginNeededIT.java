package dev.omatheusmesmo.vintelli.acp;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import org.junit.jupiter.api.Test;

@QuarkusIntegrationTest
@WithTestResource(AuthRequiredAcpAgentResource.class)
class VintelliAcpLoginNeededIT {

    @Test
    void anAgentThatRequiresLoginFailsTheStartBeforeASessionOpens() {
        given().queryParam("agent", "opencode").post("/acp/probe/chat-session").then()
                .statusCode(200).body("state", equalTo("ERROR"));
    }
}
