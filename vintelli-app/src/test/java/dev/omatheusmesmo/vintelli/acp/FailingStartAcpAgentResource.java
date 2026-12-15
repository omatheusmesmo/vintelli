package dev.omatheusmesmo.vintelli.acp;

import java.util.HashMap;
import java.util.Map;

/**
 * Points the {@code opencode} preset at the {@link EchoAcpAgent} twin started with one failure mode, so a
 * start is refused by the agent itself rather than by discovery. The argument file path is a list element
 * in config, where a backslash is an escape, so the Windows separators are doubled.
 */
public abstract class FailingStartAcpAgentResource extends EchoAcpAgentResource {

    @Override
    public Map<String, String> start() {
        Map<String, String> properties = new HashMap<>(super.start());
        properties.put("vintelli.acp.enabled", "true");
        properties.put("vintelli.acp.agents.opencode.command", properties.get("vintelli.acp.probe.agent-command"));
        properties.put("vintelli.acp.agents.opencode.args", properties.get("vintelli.acp.probe.agent-args").replace("\\", "\\\\"));
        return properties;
    }
}
