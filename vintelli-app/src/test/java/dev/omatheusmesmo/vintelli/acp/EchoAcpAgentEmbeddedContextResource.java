package dev.omatheusmesmo.vintelli.acp;

import java.util.List;

/**
 * Starts the {@link EchoAcpAgent} twin advertising the embedded context prompt capability.
 */
public final class EchoAcpAgentEmbeddedContextResource extends EchoAcpAgentResource {

    @Override
    protected List<String> twinArguments() {
        return List.of("--embedded-context");
    }
}
