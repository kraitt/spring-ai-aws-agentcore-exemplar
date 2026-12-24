package com.amazonaws.guidance.customersupport.productrecommendation.agent;

import com.amazonaws.guidance.customersupport.productrecommendation.prompt.SystemPrompt;
import com.amazonaws.guidance.customersupport.productrecommendation.tools.GatewaySession;
import com.amazonaws.guidance.customersupport.productrecommendation.tools.GatewayToolProvider;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.client.McpSyncClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpHeaders;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductRecommendationAgentControllerTest {

    /** Stands in for the deployed wording, which {@code SpecialistSystemPromptsTest} in the CDK app covers. */
    private static final SystemPrompt SYSTEM_PROMPT = () -> "the deployed instructions";

    private final ChatModel chatModel = mock(ChatModel.class);

    private final GatewayToolProvider toolProvider = mock(GatewayToolProvider.class);

    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

    private McpSyncClient sponsoredClient;

    private McpSyncClient organicClient;

    private ProductRecommendationAgentController controller;

    @BeforeEach
    void setUp() {
        // ChatClient reads the model's options on every request and mutates them onto the
        // prompt, so a bare mock returning null is not enough to get through a call.
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        controller = new ProductRecommendationAgentController(ChatClient.builder(chatModel), toolProvider,
                SYSTEM_PROMPT, meterRegistry);
    }

    @Test
    void requiresACustomerId() {
        var response = controller.chat(Map.of("query", "recommend me a laptop", "session_id", "sess-1"),
                contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response",
                "Error: customer_id is required for product recommendation agent");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void requiresASessionId() {
        var response = controller.chat(Map.of("query", "recommend me a laptop", "customer_id", "cust003"),
                contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response",
                "Error: session_id is required for product recommendation agent");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void refusesToActWithoutAnAuthorizationHeader() {
        var response = controller.chat(request("recommend me a laptop"), contextWithout());

        assertThat(response).containsEntry("response",
                "Error: No Authorization header found. Cannot authenticate with Gateway.");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void sendsTheDeployedPromptAndPassesTheQueryThrough() {
        givenAGatewaySession();
        givenTheModelAnswers("Here are five laptops.");

        var response = controller.chat(request("recommend me a laptop"), contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response", "Here are five laptops.");

        var prompt = capturePrompt();
        assertThat(prompt.getInstructions().getFirst().getText()).isEqualTo("the deployed instructions");
        // The query reaches the model as the customer wrote it: this agent recommends from
        // the catalogue alone, so there is no customer framing to add.
        assertThat(prompt.getInstructions().getLast().getText()).isEqualTo("recommend me a laptop");
    }

    @Test
    void stillAcceptsAPromptInsteadOfAQuery() {
        givenAGatewaySession();
        givenTheModelAnswers("Here are five laptops.");

        var request = new HashMap<String, Object>();
        request.put("prompt", "recommend me a laptop");
        request.put("customer_id", "cust003");
        request.put("session_id", "sess-1");

        controller.chat(request, contextWith("Bearer token-abc"));

        assertThat(capturePrompt().getInstructions().getLast().getText()).isEqualTo("recommend me a laptop");
    }

    @Test
    void closesBothGatewayClientsWhenTheCallIsDone() {
        givenAGatewaySession();
        givenTheModelAnswers("Here are five laptops.");

        controller.chat(request("recommend me a laptop"), contextWith("Bearer token-abc"));

        verify(sponsoredClient).close();
        verify(organicClient).close();
    }

    @Test
    void reportsAGatewayFailureInsteadOfThrowing() {
        when(toolProvider.open("Bearer token-abc"))
                .thenThrow(new IllegalStateException("ORGANIC_GATEWAY_ID environment variable not set"));

        var response = controller.chat(request("recommend me a laptop"), contextWith("Bearer token-abc"));

        assertThat(response.get("response").toString()).startsWith("Unable to generate recommendations: ")
                .contains("ORGANIC_GATEWAY_ID environment variable not set");
    }

    @Test
    void countsEveryAuthenticatedInvocation() {
        givenAGatewaySession();
        givenTheModelAnswers("Done.");

        controller.chat(request("a"), contextWith("Bearer token-abc"));
        controller.chat(request("b"), contextWith("Bearer token-abc"));

        assertThat(meterRegistry.counter("custom.agent.invocations", "agent", "product-recommendation-agent").count())
                .isEqualTo(2.0d);
    }

    private void givenAGatewaySession() {
        sponsoredClient = mock(McpSyncClient.class);
        organicClient = mock(McpSyncClient.class);
        when(toolProvider.open("Bearer token-abc"))
                .thenReturn(new GatewaySession(List.of(sponsoredClient, organicClient), List.of()));
    }

    private void givenTheModelAnswers(String text) {
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }

    private Prompt capturePrompt() {
        var captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        return captor.getValue();
    }

    private static Map<String, Object> request(String query) {
        return Map.of("query", query, "customer_id", "cust003", "session_id", "sess-1");
    }

    private static AgentCoreContext contextWith(String authorization) {
        var headers = new HttpHeaders();
        headers.add("Authorization", authorization);
        return new AgentCoreContext(headers);
    }

    private static AgentCoreContext contextWithout() {
        return new AgentCoreContext(new HttpHeaders());
    }
}
