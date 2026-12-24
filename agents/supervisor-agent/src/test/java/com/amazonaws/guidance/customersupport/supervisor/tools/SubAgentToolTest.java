package com.amazonaws.guidance.customersupport.supervisor.tools;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeCognitoIdentityProviderClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeSsmClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeStsClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers the sequence every sub-agent tool shares, exercised through
 * {@link OrderManagementTool} because {@link SubAgentTool} is abstract. The parts that differ
 * between the four tools are covered by {@link SubAgentToolDescriptorTest}.
 *
 * <p>
 * The collaborators are fakes rather than mocks so the assertions land on what would have
 * gone over the wire — the URL, the forwarded token, and the JSON body — instead of on calls
 * to a mock.
 */
class SubAgentToolTest {

    private static final String PARAMETER_NAME = "/agents/order/runtime-id";

    private static final String FAILURE_PREFIX = "Unable to retrieve order information: ";

    private FakeCognitoIdentityProviderClient cognitoClient;

    private FakeSsmClient ssmClient;

    private RecordingInterceptor interceptor;

    private SubAgentToolSupport support;

    @BeforeEach
    void setUp() {
        cognitoClient = new FakeCognitoIdentityProviderClient().answering("sub-1",
                software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType.builder()
                        .name("custom:customer_id")
                        .value("CUST-1")
                        .build());
        ssmClient = new FakeSsmClient().withParameter(PARAMETER_NAME, "runtime-abc");
        interceptor = new RecordingInterceptor().responding(HttpStatus.OK, "the order answer");
        support = new SubAgentToolSupport("eu-west-1", new CognitoUserService(cognitoClient), ssmClient,
                new FakeStsClient("123456789012"),
                org.springframework.web.client.RestClient.builder().requestInterceptor(interceptor));
    }

    private OrderManagementTool tool() {
        return new OrderManagementTool(PARAMETER_NAME, support);
    }

    private static ToolContext toolContext(String authorization, String sessionId) {
        var headers = new HttpHeaders();
        if (authorization != null) {
            headers.add(AgentCoreHeaders.AUTHORIZATION, authorization);
        }
        if (sessionId != null) {
            headers.add(AgentCoreHeaders.SESSION_ID, sessionId);
        }
        return new ToolContext(AgentCoreToolContext.of(new AgentCoreContext(headers)));
    }

    // --- the paths that return a message the model can read ------------------------------

    @Test
    void reportsAMissingRequestContextRatherThanThrowing() {
        assertThat(tool().findOrderDetails("where is my order", null))
                .isEqualTo(FAILURE_PREFIX + "Request context not available");
    }

    @Test
    void reportsAMissingRequestContextWhenTheChatRequestCarriedNone() {
        assertThat(tool().findOrderDetails("where is my order", new ToolContext(Map.of())))
                .isEqualTo(FAILURE_PREFIX + "Request context not available");
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   " })
    void reportsAMissingTokenWhenTheRequestCarriedNoUsableAuthorization(String authorization) {
        assertThat(tool().findOrderDetails("where is my order", toolContext(authorization, "session-1")))
                .isEqualTo(FAILURE_PREFIX + "Authentication token not available");
    }

    @Test
    void reportsAMissingTokenWhenTheRequestCarriedNoAuthorizationHeaderAtAll() {
        assertThat(tool().findOrderDetails("where is my order", toolContext(null, "session-1")))
                .isEqualTo(FAILURE_PREFIX + "Authentication token not available");
    }

    @Test
    void reportsAMissingCustomerIdWhenTheTokenResolvesToAUserWithoutOne() {
        cognitoClient.answering("sub-1");

        assertThat(tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1")))
                .isEqualTo(FAILURE_PREFIX + "Customer ID not available");
    }

    @Test
    void namesTheEnvironmentVariableWhenTheRuntimeIdParameterWasNotConfigured() {
        var unconfigured = new OrderManagementTool("", support);

        assertThat(unconfigured.findOrderDetails("where is my order", toolContext("Bearer token", "session-1")))
                .isEqualTo(FAILURE_PREFIX + "ORDER_MANAGEMENT_AGENT_RUNTIME_ID_PARAM environment variable not set");
    }

    @Test
    void reportsTheFailureWhenTheRuntimeIdCannotBeRead() {
        ssmClient.failingWith(software.amazon.awssdk.services.ssm.model.SsmException.builder()
                .message("parameter store is unavailable")
                .build());

        assertThat(tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1")))
                .startsWith(FAILURE_PREFIX)
                .contains("parameter store is unavailable");
    }

    @Test
    void reportsTheStatusAndBodyWhenTheRuntimeAnswersWithAnError() {
        interceptor.responding(HttpStatus.FORBIDDEN, "{\"message\":\"denied\"}");

        assertThat(tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1")))
                .isEqualTo(FAILURE_PREFIX + "HTTP 403: {\"message\":\"denied\"}");
    }

    @Test
    void reportsTheFailureWhenTheRuntimeCannotBeReached() {
        interceptor.failingWith(new IOException("connection refused"));

        assertThat(tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1")))
                .startsWith(FAILURE_PREFIX)
                .contains("connection refused");
    }

    @Test
    void doesNotCallTheRuntimeWhenTheRequestCannotBeAuthenticated() {
        tool().findOrderDetails("where is my order", toolContext(null, "session-1"));

        assertThat(interceptor.captured()).isEmpty();
    }

    // --- the successful path --------------------------------------------------------------

    @Test
    void returnsWhateverTheSubAgentAnswered() {
        assertThat(tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1")))
                .isEqualTo("the order answer");
    }

    @Test
    void namespacesTheSessionToTheSubAgentSoItsMemoryDoesNotShareTheSupervisors() {
        tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1"));

        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.SESSION_ID))
                .isEqualTo("session-1-order");
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   " })
    void inventsASessionWhenTheRequestCarriedNoUsableOne(String sessionId) {
        tool().findOrderDetails("where is my order", toolContext("Bearer token", sessionId));

        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.SESSION_ID))
                .matches("[0-9a-f-]{36}-order");
    }

    @Test
    void inventsASessionWhenTheRequestCarriedNoSessionHeaderAtAll() {
        tool().findOrderDetails("where is my order", toolContext("Bearer token", null));

        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.SESSION_ID))
                .matches("[0-9a-f-]{36}-order");
    }

    @Test
    void forwardsTheCallersTokenAsTheAuthorizationHeader() {
        tool().findOrderDetails("where is my order", toolContext("Bearer caller-token", "session-1"));

        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.AUTHORIZATION))
                .isEqualTo("Bearer caller-token");
    }

    /**
     * The sub-agents read snake case field names, so this pins the wire format rather than
     * the record's Java names — a Jackson upgrade that stopped honouring {@code @JsonProperty}
     * would break the sub-agents and nothing else would notice.
     */
    @Test
    void sendsThePayloadTheSubAgentEntrypointsRead() throws Exception {
        tool().findOrderDetails("where is my order", toolContext("Bearer caller-token", "session-1"));

        JSONAssert.assertEquals("""
                {
                  "query": "where is my order",
                  "customer_id": "CUST-1",
                  "session_id": "session-1-order",
                  "jwt_token": "Bearer caller-token"
                }
                """, interceptor.onlyRequest().body(), true);
    }

    @Test
    void repeatsTheSessionIdInTheBodyAndOnTheHeader() {
        tool().findOrderDetails("where is my order", toolContext("Bearer token", "session-1"));

        var request = interceptor.onlyRequest();
        assertThat(request.body()).contains("\"session_id\":\"" + request.headers().getFirst(AgentCoreHeaders.SESSION_ID) + "\"");
    }

    @Test
    void resolvesTheRuntimeIdOnceAcrossRepeatedCalls() {
        tool().findOrderDetails("first", toolContext("Bearer token", "session-1"));
        tool().findOrderDetails("second", toolContext("Bearer token", "session-1"));

        assertThat(ssmClient.requestedNames()).containsExactly(PARAMETER_NAME);
        assertThat(interceptor.captured()).hasSize(2);
    }

}
