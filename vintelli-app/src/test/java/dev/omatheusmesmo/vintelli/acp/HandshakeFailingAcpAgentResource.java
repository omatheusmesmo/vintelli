package dev.omatheusmesmo.vintelli.acp;

import java.util.List;

public final class HandshakeFailingAcpAgentResource extends FailingStartAcpAgentResource {

    @Override
    protected List<String> twinArguments() {
        return List.of("--handshake-fails");
    }
}
