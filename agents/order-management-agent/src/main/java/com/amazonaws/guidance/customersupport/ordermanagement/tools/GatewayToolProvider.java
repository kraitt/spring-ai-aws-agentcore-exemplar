package com.amazonaws.guidance.customersupport.ordermanagement.tools;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Opens MCP sessions to the AgentCore Gateway on behalf of the customer being served.
 *
 * <p>
 * A session is built per invocation rather than shared. The gateway authorises against the
 * bearer token the session was opened with, and the supervisor invokes this runtime for
 * different customers concurrently, so one long-lived client would hand every caller the
 * first caller's authority.
 */
@Component
public class GatewayToolProvider {

    private static final Logger logger = LoggerFactory.getLogger(GatewayToolProvider.class);

    private static final String BEARER_PREFIX = "Bearer ";

    private static final McpSchema.Implementation CLIENT_INFO =
            McpSchema.Implementation.builder("order-management-agent", "1.0.0").build();

    private final GatewayProperties properties;

    public GatewayToolProvider(final GatewayProperties properties) {
        this.properties = properties;
        if (!properties.isConfigured()) {
            logger.warn("GATEWAY_ID is not set; the agent has no tools and every request will fail");
        }
    }

    /**
     * Connects to the gateway as the customer whose token is supplied and discovers its tools.
     * @param bearerToken the caller's {@code Authorization} header, with or without the
     * {@code Bearer} scheme
     * @return an open session, which the caller must close
     * @throws IllegalStateException when no gateway id was configured
     * @throws RuntimeException when the gateway cannot be reached or refuses the token
     */
    public GatewaySession open(String bearerToken) {
        if (!properties.isConfigured()) {
            throw new IllegalStateException("GATEWAY_ID environment variable not set");
        }

        var transport = HttpClientStreamableHttpTransport.builder(properties.baseUri())
                .connectTimeout(properties.connectTimeout())
                .httpRequestCustomizer(bearerTokenCustomizer(bearerToken))
                .build();

        var client = McpClient.sync(transport)
                .clientInfo(CLIENT_INFO)
                .requestTimeout(properties.requestTimeout())
                .build();

        try {
            client.initialize();
            var toolCallbacks = collectToolCallbacks(client);
            logger.info("Discovered {} gateway tools: {}", toolCallbacks.size(),
                    toolCallbacks.stream().map(callback -> callback.getToolDefinition().name()).toList());
            return new GatewaySession(client, toolCallbacks);
        }
        catch (RuntimeException ex) {
            // The session never reached the caller, so nothing else will close it.
            client.close();
            throw ex;
        }
    }

    /**
     * Reads every tool the gateway offers, following the pagination cursor.
     * <p>
     * Spring AI's {@code SyncMcpToolCallbackProvider} would be the obvious thing to use here,
     * but it calls {@code listTools()} once and ignores {@code nextCursor}, which would
     * silently drop tools once the gateway grows past a page.
     * @param client an initialised client
     * @return a callback per tool, named as the gateway names it
     */
    static List<ToolCallback> collectToolCallbacks(McpSyncClient client) {
        var toolCallbacks = new ArrayList<ToolCallback>();
        String cursor = null;
        do {
            McpSchema.ListToolsResult page = client.listTools(cursor);
            for (McpSchema.Tool tool : page.tools()) {
                toolCallbacks.add(SyncMcpToolCallback.builder()
                        .mcpClient(client)
                        .tool(tool)
                        // Passed through unchanged: the default generator prefixes tool names
                        // with the client's, and the system prompt names them as the gateway
                        // publishes them.
                        .prefixedToolName(tool.name())
                        .build());
            }
            cursor = page.nextCursor();
        }
        while (cursor != null);
        return List.copyOf(toolCallbacks);
    }

    /**
     * Puts the caller's token on every request the transport makes.
     * @param bearerToken the token, with or without the {@code Bearer} scheme
     */
    static McpSyncHttpClientRequestCustomizer bearerTokenCustomizer(String bearerToken) {
        var headerValue = bearerToken.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())
                ? bearerToken : BEARER_PREFIX + bearerToken;
        return (requestBuilder, method, uri, body, context) -> requestBuilder.header("Authorization", headerValue);
    }
}
