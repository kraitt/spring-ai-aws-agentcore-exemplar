package com.amazonaws.guidance.customersupport.productrecommendation.tools;

import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;

/**
 * One customer's connections to the gateways, held open for the length of a single
 * invocation.
 *
 * <p>
 * The callbacks keep a reference to the client they came from, so the session has to outlive
 * the model call that uses them — hence a value carrying both, closed together in a
 * try-with-resources.
 *
 * @param clients the MCP clients authenticated as the customer being served, one per gateway
 * @param toolCallbacks every tool those gateways offer, in discovery order
 */
public record GatewaySession(List<McpSyncClient> clients, List<ToolCallback> toolCallbacks) implements AutoCloseable {

    /**
     * Closes every client, even if one of them fails. A client that throws on close would
     * otherwise leave the connections behind it open for the rest of the container's life.
     */
    @Override
    public void close() {
        RuntimeException failure = null;
        for (McpSyncClient client : clients) {
            try {
                client.close();
            }
            catch (RuntimeException ex) {
                if (failure == null) {
                    failure = ex;
                }
                else {
                    failure.addSuppressed(ex);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
