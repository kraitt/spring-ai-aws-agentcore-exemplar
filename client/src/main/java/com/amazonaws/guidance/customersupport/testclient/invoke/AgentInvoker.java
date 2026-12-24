package com.amazonaws.guidance.customersupport.testclient.invoke;

import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Invokes the supervisor agent's AgentCore runtime as a signed-in customer. */
public class AgentInvoker {

    private static final String SESSION_ID_HEADER = "X-Amzn-Bedrock-AgentCore-Runtime-Session-Id";

    private final RestClient restClient;

    private final InvocationEventParser parser;

    private final String agentCoreEndpoint;

    public AgentInvoker(RestClient restClient, InvocationEventParser parser, String region) {
        this.restClient = restClient;
        this.parser = parser;
        this.agentCoreEndpoint = "https://bedrock-agentcore.%s.amazonaws.com".formatted(region);
    }

    /**
     * @param runtimeArn the supervisor runtime to invoke
     * @param token the customer's Cognito access token
     * @param sessionId the AgentCore session to invoke under
     * @param prompt what to ask
     * @param listener notified as the response is read
     * @return what the invocation produced
     * @throws InvocationException when the runtime answers with a non-success status or the
     * response cannot be read
     */
    public InvocationResult invoke(String runtimeArn, String token, String sessionId, String prompt,
            InvocationEventListener listener) {
        var escapedArn = UriUtils.encode(runtimeArn, StandardCharsets.UTF_8);
        var url = "%s/runtimes/%s/invocations?qualifier=DEFAULT".formatted(agentCoreEndpoint, escapedArn);

        return restClient.post()
                // Pre-built rather than templated: the ARN is already percent-encoded and
                // template expansion would encode it a second time.
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .header(SESSION_ID_HEADER, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("prompt", prompt))
                // exchange rather than retrieve so the body is parsed as a stream inside the
                // call, while the connection is still open.
                .exchange((request, response) -> {
                    if (response.getStatusCode().isError()) {
                        throw new InvocationException(
                                "HTTP %d: %s".formatted(response.getStatusCode().value(), readErrorBody(response)));
                    }
                    return parser.parse(response.getBody(), listener);
                });
    }

    private static String readErrorBody(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            return "<unreadable body>";
        }
    }
}
