package com.amazonaws.guidance.customersupport.productrecommendation.tools;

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
 * Opens MCP sessions to the sponsored and organic gateways on behalf of the customer being
 * served.
 *
 * <p>
 * A session is built per invocation rather than shared. The gateways authorise against the
 * bearer token the session was opened with, and the supervisor invokes this runtime for
 * different customers concurrently, so one long-lived client would hand every caller the
 * first caller's authority.
 */
@Component
public class GatewayToolProvider {

    private static final Logger logger = LoggerFactory.getLogger(GatewayToolProvider.class);

    private static final String BEARER_PREFIX = "Bearer ";

    private static final McpSchema.Implementation CLIENT_INFO =
            McpSchema.Implementation.builder("product-recommendation-agent", "1.0.0").build();

    private final GatewayProperties properties;

    public GatewayToolProvider(final GatewayProperties properties) {
        this.properties = properties;
        if (!properties.isConfigured()) {
            logger.warn("{}; the agent has no tools and every request will fail", properties.missingDescription());
        }
    }

    /**
     * Connects to both gateways as the customer whose token is supplied and discovers their
     * tools.
     * <p>
     * Both gateways are opened together because the agent's answer blends their catalogues; a
     * session holding only half of them would let the model quietly recommend sponsored
     * products alone.
     * @param bearerToken the caller's {@code Authorization} header, with or without the
     * {@code Bearer} scheme
     * @return an open session over every gateway tool, which the caller must close
     * @throws IllegalStateException when either gateway id is missing
     * @throws RuntimeException when a gateway cannot be reached or refuses the token
     */
    public GatewaySession open(String bearerToken) {
        if (!properties.isConfigured()) {
            throw new IllegalStateException(properties.missingDescription());
        }

        var clients = new ArrayList<McpSyncClient>();
        var toolCallbacks = new ArrayList<ToolCallback>();
        try {
            for (GatewayProperties.Gateway gateway : properties.gateways()) {
                var client = connect(gateway, bearerToken);
                // Added before discovery so a failure listing tools still closes the client.
                clients.add(client);
                var discovered = collectToolCallbacks(client);
                logger.info("Discovered {} {} gateway tools: {}", discovered.size(), gateway.name(),
                        discovered.stream().map(callback -> callback.getToolDefinition().name()).toList());
                toolCallbacks.addAll(discovered);
            }
        }
        catch (RuntimeException ex) {
            // The session never reached the caller, so nothing else will close what is open.
            closeQuietly(clients);
            throw ex;
        }

        return new GatewaySession(List.copyOf(clients), List.copyOf(toolCallbacks));
    }

    /**
     * Opens and initialises a client against one gateway.
     * @return an initialised client the caller owns
     */
    private McpSyncClient connect(GatewayProperties.Gateway gateway, String bearerToken) {
        var transport = HttpClientStreamableHttpTransport.builder(gateway.baseUri())
                .connectTimeout(properties.connectTimeout())
                .httpRequestCustomizer(bearerTokenCustomizer(bearerToken))
                .build();

        var client = McpClient.sync(transport)
                .clientInfo(CLIENT_INFO)
                .requestTimeout(properties.requestTimeout())
                .build();

        try {
            client.initialize();
            return client;
        }
        catch (RuntimeException ex) {
            client.close();
            throw ex;
        }
    }

    /**
     * Reads every tool a gateway offers, following the pagination cursor.
     * <p>
     * Spring AI's {@code SyncMcpToolCallbackProvider} would be the obvious thing to use here,
     * but it calls {@code listTools()} once and ignores {@code nextCursor}, which would
     * silently drop tools once a gateway grows past a page.
     * @param client an initialised client
     * @return a callback per tool, named as the gateway names it but with underscores for hyphens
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
                        // Set explicitly: the default generator prefixes tool names
                        // with the client's, and both gateways would then answer to the same
                        // prefix despite publishing different tools.
                        .prefixedToolName(modelFacingName(tool.name()))
                        .build());
            }
            cursor = page.nextCursor();
        }
        while (cursor != null);
        return List.copyOf(toolCallbacks);
    }

    /**
     * Turns the name a gateway publishes into one the model can call.
     * <p>
     * The gateway names tools {@code <target>___<tool>} and target names may contain hyphens.
     * Amazon Nova fails the request with "Model produced invalid sequence as part of ToolUse"
     * when it calls such a tool, so the model is shown underscores instead. Only the name in the
     * tool definition changes: the callback still calls the gateway by the original.
     */
    private static String modelFacingName(String gatewayToolName) {
        return gatewayToolName.replace('-', '_');
    }

    /**
     * Puts the caller's token on every request the transport makes.
     * @param bearerToken the token, with or without the {@code Bearer} scheme
     */
    static McpSyncHttpClientRequestCustomizer bearerTokenCustomizer(String bearerToken) {
        var headerValue = bearerToken.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length()) ? bearerToken
                : BEARER_PREFIX + bearerToken;
        return (requestBuilder, method, uri, body, context) -> requestBuilder.header("Authorization", headerValue);
    }

    /**
     * Closes clients while unwinding a failed {@link #open}, keeping the original failure as
     * the one the caller sees.
     */
    private static void closeQuietly(List<McpSyncClient> clients) {
        for (McpSyncClient client : clients) {
            try {
                client.close();
            }
            catch (RuntimeException ex) {
                logger.warn("Could not close a gateway client while abandoning the session", ex);
            }
        }
    }
}
