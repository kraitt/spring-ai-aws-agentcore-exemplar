package com.amazonaws.guidance.customersupport.productrecommendation.tools;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Where this agent's two AgentCore Gateways live and how patiently to wait for them.
 *
 * <p>
 * Sponsored and organic products are served by separate gateways so that paid placements and
 * data-driven recommendations stay independently deployable. The agent needs both: its whole
 * job is blending the two.
 *
 * @param sponsoredId id of the sponsored products gateway, set on the runtime by
 * {@code ProductRecommendationAgentStack}; blank when the agent runs outside that stack
 * @param organicId id of the organic products gateway, set the same way
 * @param region the region hosting the gateways
 * @param requestTimeout how long a single MCP request may take. Tool calls reach Lambda
 * through a gateway, so this covers a cold start as well as the call itself.
 * @param connectTimeout how long to wait for the TCP/TLS connection alone
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(String sponsoredId, String organicId, String region, Duration requestTimeout,
        Duration connectTimeout) {

    /** Environment variable carrying {@link #sponsoredId}, named in the error when it is absent. */
    static final String SPONSORED_ENVIRONMENT_VARIABLE = "SPONSORED_GATEWAY_ID";

    /** Environment variable carrying {@link #organicId}, named in the error when it is absent. */
    static final String ORGANIC_ENVIRONMENT_VARIABLE = "ORGANIC_GATEWAY_ID";

    private static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    public GatewayProperties {
        requestTimeout = requestTimeout != null ? requestTimeout : DEFAULT_REQUEST_TIMEOUT;
        connectTimeout = connectTimeout != null ? connectTimeout : DEFAULT_CONNECT_TIMEOUT;
    }

    /**
     * @return whether both gateway ids were supplied; when either is missing the agent cannot
     * offer the mix of products it promises and says so rather than dialling a nonsense host
     */
    public boolean isConfigured() {
        return missingEnvironmentVariables().isEmpty();
    }

    /**
     * @return the environment variables that should have carried a gateway id but did not, in
     * declaration order
     */
    public List<String> missingEnvironmentVariables() {
        var missing = new ArrayList<String>();
        if (isBlank(sponsoredId)) {
            missing.add(SPONSORED_ENVIRONMENT_VARIABLE);
        }
        if (isBlank(organicId)) {
            missing.add(ORGANIC_ENVIRONMENT_VARIABLE);
        }
        return List.copyOf(missing);
    }

    /**
     * @return a message naming the gateway ids that were not supplied, for the log line and
     * the failure the supervisor's model reads
     */
    public String missingDescription() {
        var missing = missingEnvironmentVariables();
        return String.join(" and ", missing)
                + (missing.size() == 1 ? " environment variable not set" : " environment variables not set");
    }

    /**
     * @return both gateways, sponsored first. The order is the order the model sees their
     * tools in, and the system prompt introduces sponsored placements first.
     */
    public List<Gateway> gateways() {
        return List.of(new Gateway("sponsored", baseUri(sponsoredId)), new Gateway("organic", baseUri(organicId)));
    }

    /**
     * @return a gateway's base URI. The MCP endpoint path is left off deliberately:
     * {@code HttpClientStreamableHttpTransport} appends its default {@code /mcp}.
     */
    private String baseUri(String id) {
        return "https://%s.gateway.bedrock-agentcore.%s.amazonaws.com".formatted(id, region);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * One of the gateways this agent draws tools from.
     *
     * @param name how the gateway is described in log messages
     * @param baseUri the host the MCP transport connects to
     */
    public record Gateway(String name, String baseUri) {
    }
}
