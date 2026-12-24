package com.amazonaws.guidance.customersupport.supervisor.tools;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeCognitoIdentityProviderClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeSsmClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeStsClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;
import software.amazon.awssdk.services.sts.model.StsException;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubAgentToolSupportTest {

    private static final String REGION = "eu-west-1";

    private static final String ACCOUNT_ID = "123456789012";

    /**
     * The ARN the support class builds, percent-encoded the way it appears in the request
     * path. Spelled out rather than derived so the test would notice the encoding changing.
     */
    private static final String ENCODED_ARN = "arn%3Aaws%3Abedrock-agentcore%3Aeu-west-1%3A123456789012"
            + "%3Aruntime%2Fruntime-abc";

    private FakeCognitoIdentityProviderClient cognitoClient;

    private FakeSsmClient ssmClient;

    private FakeStsClient stsClient;

    private RecordingInterceptor interceptor;

    private SubAgentToolSupport support;

    @BeforeEach
    void setUp() {
        cognitoClient = new FakeCognitoIdentityProviderClient();
        ssmClient = new FakeSsmClient();
        stsClient = new FakeStsClient(ACCOUNT_ID);
        interceptor = new RecordingInterceptor().responding(HttpStatus.OK, "the sub-agent answer");
        support = new SubAgentToolSupport(REGION, new CognitoUserService(cognitoClient), ssmClient, stsClient,
                RestClient.builder().requestInterceptor(interceptor));
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }

    @Test
    void reportsTheRegionItWasConfiguredWith() {
        assertThat(support.region()).isEqualTo(REGION);
    }

    // --- resolveCustomerId ---------------------------------------------------------------

    @Test
    void resolvesTheCustomerIdOffTheToken() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));

        assertThat(support.resolveCustomerId("Bearer token")).contains("CUST-1");
    }

    @Test
    void resolvesNoCustomerIdWhenTheTokenResolvesToNoUser() {
        assertThat(support.resolveCustomerId(null)).isEmpty();
    }

    @Test
    void resolvesNoCustomerIdWhenTheUserHasNoneSet() {
        cognitoClient.answering("sub-1", attribute("email", "ada@example.com"));

        assertThat(support.resolveCustomerId("Bearer token")).isEmpty();
    }

    @Test
    void resolvesNoCustomerIdWhenTheUsersIsBlank() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "   "));

        assertThat(support.resolveCustomerId("Bearer token")).isEmpty();
    }

    // --- resolveRuntimeId ----------------------------------------------------------------

    @Test
    void readsTheRuntimeIdFromParameterStore() {
        ssmClient.withParameter("/agents/order/runtime-id", "runtime-abc");

        assertThat(support.resolveRuntimeId("/agents/order/runtime-id")).isEqualTo("runtime-abc");
    }

    @Test
    void readsEachRuntimeIdOnlyOnce() {
        ssmClient.withParameter("/agents/order/runtime-id", "runtime-abc");

        support.resolveRuntimeId("/agents/order/runtime-id");
        support.resolveRuntimeId("/agents/order/runtime-id");
        support.resolveRuntimeId("/agents/order/runtime-id");

        assertThat(ssmClient.requestedNames()).containsExactly("/agents/order/runtime-id");
    }

    @Test
    void cachesEachParameterSeparately() {
        ssmClient.withParameter("/agents/order/runtime-id", "runtime-order")
                .withParameter("/agents/product/runtime-id", "runtime-product");

        assertThat(support.resolveRuntimeId("/agents/order/runtime-id")).isEqualTo("runtime-order");
        assertThat(support.resolveRuntimeId("/agents/product/runtime-id")).isEqualTo("runtime-product");
        assertThat(ssmClient.requestedNames()).containsExactly("/agents/order/runtime-id",
                "/agents/product/runtime-id");
    }

    @Test
    void propagatesTheFailureWhenParameterStoreRejectsTheRead() {
        assertThatThrownBy(() -> support.resolveRuntimeId("/agents/missing"))
                .isInstanceOf(ParameterNotFoundException.class);
    }

    @Test
    void doesNotCacheAFailedRead() {
        assertThatThrownBy(() -> support.resolveRuntimeId("/agents/missing")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> support.resolveRuntimeId("/agents/missing")).isInstanceOf(RuntimeException.class);

        assertThat(ssmClient.requestedNames()).containsExactly("/agents/missing", "/agents/missing");
    }

    // --- invokeRuntime -------------------------------------------------------------------

    @Test
    void returnsTheBodyTheRuntimeAnsweredWith() {
        assertThat(support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of("query", "hello")))
                .isEqualTo("the sub-agent answer");
    }

    @Test
    void postsToTheRuntimeInvocationsPathWithThePercentEncodedArn() {
        support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of("query", "hello"));

        assertThat(interceptor.onlyRequest().uri()).hasToString("https://bedrock-agentcore." + REGION
                + ".amazonaws.com/runtimes/" + ENCODED_ARN + "/invocations?qualifier=DEFAULT");
    }

    @Test
    void forwardsTheCallersTokenSoTheSubAgentActsAsTheCustomer() {
        support.invokeRuntime("runtime-abc", "session-1", "Bearer caller-token", Map.of("query", "hello"));

        assertThat(interceptor.onlyRequest().headers().getFirst("Authorization")).isEqualTo("Bearer caller-token");
    }

    @Test
    void sendsTheSessionIdOnTheAgentCoreSessionHeader() {
        support.invokeRuntime("runtime-abc", "session-1-order", "Bearer token", Map.of("query", "hello"));

        assertThat(interceptor.onlyRequest().headers()
                .getFirst("X-Amzn-Bedrock-AgentCore-Runtime-Session-Id")).isEqualTo("session-1-order");
    }

    @Test
    void sendsTheBodyAsJson() throws Exception {
        support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of("query", "hello"));

        var request = interceptor.onlyRequest();
        assertThat(request.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        JSONAssert.assertEquals("{\"query\":\"hello\"}", request.body(), true);
    }

    @Test
    void resolvesTheAccountFromStsOnlyOnce() {
        support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of("query", "hello"));
        support.invokeRuntime("runtime-abc", "session-2", "Bearer token", Map.of("query", "again"));

        assertThat(stsClient.callCount()).isEqualTo(1);
    }

    @Test
    void reportsTheStatusAndBodyWhenTheRuntimeAnswersWithAnError() {
        interceptor.responding(HttpStatus.NOT_FOUND, "{\"message\":\"runtime not found\"}");

        assertThatThrownBy(() -> support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of()))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(thrown -> {
                    var ex = (RestClientResponseException) thrown;
                    assertThat(ex.getStatusCode().value()).isEqualTo(404);
                    assertThat(ex.getResponseBodyAsString()).isEqualTo("{\"message\":\"runtime not found\"}");
                });
    }

    @Test
    void failsWithARestClientExceptionWhenTheRuntimeCannotBeReached() {
        interceptor.failingWith(new IOException("connection refused"));

        assertThatThrownBy(() -> support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of()))
                .isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void propagatesTheFailureWhenTheAccountCannotBeResolved() {
        stsClient.failingWith(StsException.builder().message("no credentials").build());

        assertThatThrownBy(() -> support.invokeRuntime("runtime-abc", "session-1", "Bearer token", Map.of()))
                .isInstanceOf(StsException.class);
    }

}
