package com.amazonaws.guidance.customersupport.productrecommendation.tools;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewayToolProviderTest {

    private static final URI ANY_URI = URI.create("https://gw.example.invalid/mcp");

    @Test
    void followsTheCursorUntilTheGatewayRunsOutOfTools() {
        var client = mock(McpSyncClient.class);
        when(client.listTools(null))
                .thenReturn(page("cursor-1", tool("sponsored-products___get_top_rated_sponsored")));
        when(client.listTools("cursor-1"))
                .thenReturn(page(null, tool("sponsored-products___get_sponsored_by_tier")));

        var callbacks = GatewayToolProvider.collectToolCallbacks(client);

        assertThat(callbacks).map(callback -> callback.getToolDefinition().name())
                .containsExactly("sponsored_products___get_top_rated_sponsored",
                        "sponsored_products___get_sponsored_by_tier");
    }

    @Test
    void doesNotPrefixToolNamesWithTheClients() {
        var client = mock(McpSyncClient.class);
        when(client.listTools(null)).thenReturn(page(null, tool("organic-products___get_most_popular")));

        var callbacks = GatewayToolProvider.collectToolCallbacks(client);

        // The default prefix generator names tools after the MCP client, which would give the
        // sponsored and organic tools the same prefix despite coming from different gateways.
        assertThat(callbacks).singleElement()
                .extracting(callback -> callback.getToolDefinition().name())
                .isEqualTo("organic_products___get_most_popular");
    }

    @Test
    void hidesHyphensFromTheModelButCallsTheGatewayByItsOwnName() {
        var client = mock(McpSyncClient.class);
        when(client.listTools(null)).thenReturn(page(null, tool("organic-products___get_most_popular")));
        when(client.callTool(any())).thenReturn(McpSchema.CallToolResult.builder().addTextContent("found").build());

        var callback = GatewayToolProvider.collectToolCallbacks(client).getFirst();
        callback.call("{}");

        // Amazon Nova fails the whole request when it calls a tool with a hyphen in its name,
        // while the gateway only answers to the name it published.
        assertThat(callback.getToolDefinition().name()).isEqualTo("organic_products___get_most_popular");
        var request = ArgumentCaptor.forClass(McpSchema.CallToolRequest.class);
        verify(client).callTool(request.capture());
        assertThat(request.getValue().name()).isEqualTo("organic-products___get_most_popular");
    }

    @Test
    void refusesToOpenASessionWithoutBothGatewayIds() {
        var provider = new GatewayToolProvider(new GatewayProperties("", "", "eu-west-1", null, null));

        assertThatIllegalStateException().isThrownBy(() -> provider.open("Bearer token-abc"))
                .withMessage("SPONSORED_GATEWAY_ID and ORGANIC_GATEWAY_ID environment variables not set");
    }

    @Test
    void refusesToOpenASessionWhenOnlyOneGatewayIsConfigured() {
        var provider = new GatewayToolProvider(new GatewayProperties("sponsored123", "", "eu-west-1", null, null));

        // Half a session would let the model recommend sponsored placements alone.
        assertThatIllegalStateException().isThrownBy(() -> provider.open("Bearer token-abc"))
                .withMessage("ORGANIC_GATEWAY_ID environment variable not set");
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
