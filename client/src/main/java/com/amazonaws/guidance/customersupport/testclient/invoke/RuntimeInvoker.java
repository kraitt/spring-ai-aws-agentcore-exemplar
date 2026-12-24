package com.amazonaws.guidance.customersupport.testclient.invoke;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Invokes an AgentCore runtime as a signed-in customer and reports what came back, whatever
 * came back.
 *
 * <p>
 * The field the payload is keyed by differs per runtime: the supervisor is sent a
 * {@code prompt} and the sub-agents a {@code query}. The caller says which it wants rather than
 * this guessing from the ARN, since the caller already knows what it is invoking.
 *
 * <p>
 * Separate from {@link AgentInvoker}, which the scenario harness uses against the supervisor:
 * that one parses the server-sent event stream frame by frame and throws on an error status,
 * whereas the checks want the status as data and the body only to see whether there was one.
 */
@Component
public class RuntimeInvoker {

    private static final String SESSION_ID_HEADER = "X-Amzn-Bedrock-AgentCore-Runtime-Session-Id";

    private final RestClient restClient;

    public RuntimeInvoker(RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * @param runtimeArn the runtime to invoke
     * @param region the region it is deployed in
     * @param token the customer's Cognito access token
     * @param customerId the customer to ask as
     * @param sessionId the AgentCore session to invoke under
     * @param payload which field this runtime reads what it is asked from
     * @param text what to ask
     * @return what the runtime answered, whatever its status: an error status is something
     * for the check to report rather than something to throw over
     */
    public Invocation invoke(String runtimeArn, String region, String token, String customerId, String sessionId,
            Payload payload, String text) {
        var escapedArn = UriUtils.encode(runtimeArn, StandardCharsets.UTF_8);
        var url = "https://bedrock-agentcore.%s.amazonaws.com/runtimes/%s/invocations?qualifier=DEFAULT"
            .formatted(region, escapedArn);

        try {
            return restClient.post()
                // Pre-built rather than templated: the ARN is already percent-encoded and
                // template expansion would encode it a second time.
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .header(SESSION_ID_HEADER, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customer_id", customerId, "session_id", sessionId, payload.field(), text))
                // exchange rather than retrieve so an error status is data rather than an
                // exception, and so the body is read while the connection is still open.
                .exchange((request, response) -> new Invocation(url, response.getStatusCode().value(),
                        readBody(response)));
        }
        catch (Exception ex) {
            // A request that never got a status at all -- a timeout, a DNS failure -- reported
            // as status 0 with an error body.
            return new Invocation(url, 0, ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
    }

    /** Which field of the request body a runtime reads what it is asked from. */
    public enum Payload {

        /** What the supervisor reads, and what every {@code 03_supervisor} script sends it. */
        PROMPT("prompt"),

        /** What the sub-agents read, and what every {@code 02_sub_agents} script sends them. */
        QUERY("query");

        private final String field;

        Payload(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }
    }

    private static String readBody(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            return "";
        }
    }

    /**
     * What one invocation answered with.
     *
     * @param endpoint the URL invoked, which the check prints
     * @param status the HTTP status, 0 when the request never got one
     * @param body the response body, empty when there was none
     */
    public record Invocation(String endpoint, int status, String body) {

        /** @return whether the runtime answered 200, which is what counts as success */
        public boolean succeeded() {
            return status == 200;
        }

        /** @return whether anything came back at all, which is asserted separately */
        public boolean hasBody() {
            return body != null && !body.isBlank();
        }
    }
}
