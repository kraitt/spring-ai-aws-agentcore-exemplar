package com.amazonaws.guidance.customersupport.ordermanagement.tools;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayToolProviderTest {

    private static final URI ANY_URI = URI.create("https://gw.example.invalid/mcp");

    @Test
    void followsTheCursorUntilTheGatewayRunsOutOfTools() {
        var client = mock(McpSyncClient.class);
        when(client.listTools(null)).thenReturn(page("cursor-1", tool("orders___get_orders")));
        when(client.listTools("cursor-1")).thenReturn(page(null, tool("inventory___get_inventory")));

        var callbacks = GatewayToolProvider.collectToolCallbacks(client);

        assertThat(callbacks).map(callback -> callback.getToolDefinition().name())
                .containsExactly("orders___get_orders", "inventory___get_inventory");
    }

    @Test
    void keepsTheGatewaysOwnToolNames() {
        var client = mock(McpSyncClient.class);
        when(client.listTools(null)).thenReturn(page(null, tool("orders___get_orders_summary")));

        var callbacks = GatewayToolProvider.collectToolCallbacks(client);

        // The default prefix generator would rename these after the MCP client; the model has
        // to see the names the gateway publishes, because the system prompt names them.
        assertThat(callbacks).singleElement()
                .extracting(callback -> callback.getToolDefinition().name())
                .isEqualTo("orders___get_orders_summary");
    }

    @Test
    void refusesToOpenASessionWithoutAGatewayId() {
        var provider = new GatewayToolProvider(new GatewayProperties("", "eu-west-1", null, null));

        assertThatIllegalStateException().isThrownBy(() -> provider.open("Bearer token-abc"))
                .withMessage("GATEWAY_ID environment variable not set");
    }

    @Test
    void addsTheBearerSchemeWhenTheHeaderArrivesWithout() {
        assertThat(authorizationHeaderFor("token-abc")).isEqualTo("Bearer token-abc");
    }

    @Test
    void leavesAnExistingBearerSchemeAlone() {
        assertThat(authorizationHeaderFor("Bearer token-abc")).isEqualTo("Bearer token-abc");
    }

    private static String authorizationHeaderFor(String token) {
        var requestBuilder = HttpRequest.newBuilder(ANY_URI);
        GatewayToolProvider.bearerTokenCustomizer(token)
                .customize(requestBuilder, "POST", ANY_URI, "{}", McpTransportContext.EMPTY);
        return requestBuilder.GET().build().headers().firstValue("Authorization").orElseThrow();
    }

    private static McpSchema.ListToolsResult page(String nextCursor, McpSchema.Tool... tools) {
        return new McpSchema.ListToolsResult(List.of(tools), nextCursor, null);
    }

    private static McpSchema.Tool tool(String name) {
        return McpSchema.Tool.builder(name, Map.of("type", "object", "properties", Map.of()))
                .description("A gateway tool called " + name)
                .build();
    }
}
