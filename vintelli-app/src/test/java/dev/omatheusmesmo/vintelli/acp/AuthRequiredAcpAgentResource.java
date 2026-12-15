package dev.omatheusmesmo.vintelli.acp;

import java.util.List;

public final class AuthRequiredAcpAgentResource extends FailingStartAcpAgentResource {

    @Override
    protected List<String> twinArguments() {
        return List.of("--auth-required");
    }
}
