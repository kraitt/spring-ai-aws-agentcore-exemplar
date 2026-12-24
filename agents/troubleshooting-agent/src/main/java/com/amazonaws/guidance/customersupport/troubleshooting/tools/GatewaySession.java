package com.amazonaws.guidance.customersupport.troubleshooting.tools;

import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;

/**
 * One customer's connection to the gateway, held open for the length of a single invocation.
 *
 * <p>
 * The callbacks keep a reference to the client, so the session has to outlive the model call
 * that uses them — hence a value carrying both, closed together in a try-with-resources.
 *
 * @param client the MCP client authenticated as the customer being served
 * @param toolCallbacks every tool the gateway offers that client, in discovery order
 */
public record GatewaySession(McpSyncClient client, List<ToolCallback> toolCallbacks) implements AutoCloseable {

    @Override
    public void close() {
        client.close();
    }
}
