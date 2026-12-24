package com.amazonaws.guidance.customersupport.troubleshooting.tools;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Where the AgentCore Gateway lives and how patiently to wait for it.
 *
 * @param id the gateway id, set on the runtime by {@code TroubleshootingAgentStack}; blank
 * when the agent runs outside that stack
 * @param region the region hosting the gateway
 * @param requestTimeout how long a single MCP request may take. Tool calls reach Lambda
 * through the gateway, so this covers a cold start as well as the knowledge base retrieval
 * itself.
 * @param connectTimeout how long to wait for the TCP/TLS connection alone
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(String id, String region, Duration requestTimeout, Duration connectTimeout) {

    private static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    public GatewayProperties {
        requestTimeout = requestTimeout != null ? requestTimeout : DEFAULT_REQUEST_TIMEOUT;
        connectTimeout = connectTimeout != null ? connectTimeout : DEFAULT_CONNECT_TIMEOUT;
    }

    /**
     * @return whether a gateway id was supplied; when it was not, the agent cannot reach the
     * knowledge base and says so rather than dialling a nonsense host
     */
    public boolean isConfigured() {
        return id != null && !id.isBlank();
    }

    /**
     * @return the gateway's base URI. The MCP endpoint path is left off deliberately:
     * {@code HttpClientStreamableHttpTransport} appends its default {@code /mcp}.
     */
    public String baseUri() {
        return "https://%s.gateway.bedrock-agentcore.%s.amazonaws.com".formatted(id, region);
    }
}
