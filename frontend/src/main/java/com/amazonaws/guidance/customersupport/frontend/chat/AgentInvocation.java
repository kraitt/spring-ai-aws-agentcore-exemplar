package com.amazonaws.guidance.customersupport.frontend.chat;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Invokes the supervisor's AgentCore runtime as the signed-in customer.
 *
 * <p>
 * The customer's own access token is the only credential involved. Nothing here holds or
 * acquires an AWS identity: this is the same request the browser would make if CORS allowed it.
 */
@Component
public class AgentInvocation {

    private static final String SESSION_ID_HEADER = "X-Amzn-Bedrock-AgentCore-Runtime-Session-Id";

    private final ClientHttpRequestFactory requestFactory;

    private final ObjectMapper objectMapper;

    private final String invocationUrl;

    public AgentInvocation(ClientHttpRequestFactory requestFactory, ObjectMapper objectMapper,
            DeploymentOutputs outputs) {
        this.requestFactory = requestFactory;
        this.objectMapper = objectMapper;
        this.invocationUrl = "https://bedrock-agentcore.%s.amazonaws.com/runtimes/%s/invocations?qualifier=DEFAULT"
                .formatted(outputs.region(), UriUtils.encode(outputs.supervisorRuntimeArn(), StandardCharsets.UTF_8));
    }

    /**
     * @param accessToken the customer's Cognito access token, which the runtime's authorizer
     * validates
     * @param conversationId the AgentCore session to invoke under
     * @param prompt what to ask
     * @return the runtime's response, <strong>still open</strong>. The caller owns it and must
     * close it
     * @throws IOException when the request cannot be sent at all
     * <p>
     * The response is handed back open rather than consumed here so that its status can be
     * inspected before the servlet response is committed -- which is what makes it possible to
     * refresh an expired token and retry. A {@code RestClient.exchange} callback closes the
     * response when it returns, so the status would only be readable once it was too late to
     * act on it.
     */
    public ClientHttpResponse open(String accessToken, String conversationId, String prompt) throws IOException {
        // Built from a pre-encoded string rather than a URI template: the ARN is already
        // percent-encoded, and template expansion would encode the percent signs again.
        var request = requestFactory.createRequest(URI.create(invocationUrl), HttpMethod.POST);

        var headers = request.getHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        headers.set(SESSION_ID_HEADER, conversationId);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.TEXT_EVENT_STREAM));

        request.getBody().write(objectMapper.writeValueAsBytes(Map.of("prompt", prompt)));
        return request.execute();
    }

}
