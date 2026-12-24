package com.amazonaws.guidance.customersupport.ordermanagement.agent;

import com.amazonaws.guidance.customersupport.ordermanagement.prompt.SystemPromptTemplate;
import com.amazonaws.guidance.customersupport.ordermanagement.tools.GatewaySession;
import com.amazonaws.guidance.customersupport.ordermanagement.tools.GatewayToolProvider;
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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderManagementAgentControllerTest {

    /** Stands in for the deployed wording, which {@code SpecialistSystemPromptsTest} in the CDK app covers. */
    private static final SystemPromptTemplate SYSTEM_PROMPT = customer -> "Current customer: " + customer;

    private final ChatModel chatModel = mock(ChatModel.class);

    private final GatewayToolProvider toolProvider = mock(GatewayToolProvider.class);

    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

    private OrderManagementAgentController controller;

    @BeforeEach
    void setUp() {
        // ChatClient reads the model's options on every request and mutates them onto the
        // prompt, so a bare mock returning null is not enough to get through a call.
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        controller = new OrderManagementAgentController(ChatClient.builder(chatModel), toolProvider,
                SYSTEM_PROMPT, meterRegistry);
    }

    @Test
    void refusesToActWithoutAnAuthorizationHeader() {
        var response = controller.chat(Map.of("query", "where is my order"), contextWithout());

        assertThat(response).containsEntry("response",
                "Error: No Authorization header found. Cannot authenticate with Gateway.");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void namesTheCustomerInTheSystemPromptAndTheQuery() {
        givenAGatewaySessionWithNoTools();
        givenTheModelAnswers("Your order shipped yesterday.");

        var response = controller.chat(Map.of(
                "query", "where is my order",
                "customer_id", "cust003",
                "session_id", "sess-1"), contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response", "Your order shipped yesterday.");

        var prompt = capturePrompt();
        assertThat(prompt.getInstructions().getFirst().getText()).contains("Current customer: cust003");
        assertThat(prompt.getInstructions().getLast().getText())
                .isEqualTo("[Session: sess-1] Customer cust003: where is my order");
    }

    @Test
    void fallsBackToUnknownWhenNoCustomerArrives() {
        givenAGatewaySessionWithNoTools();
        givenTheModelAnswers("I need a little more to go on.");

        controller.chat(Map.of("query", "where is my order"), contextWith("Bearer token-abc"));

        var prompt = capturePrompt();
        assertThat(prompt.getInstructions().getFirst().getText()).contains("Current customer: unknown");
        assertThat(prompt.getInstructions().getLast().getText()).isEqualTo("where is my order");
    }

    @Test
    void reportsAGatewayFailureInsteadOfThrowing() {
        when(toolProvider.open("Bearer token-abc"))
                .thenThrow(new IllegalStateException("GATEWAY_ID environment variable not set"));

        var response = controller.chat(Map.of("query", "where is my order"), contextWith("Bearer token-abc"));

        assertThat(response.get("response").toString())
                .startsWith("Unable to answer the order management request: ")
                .contains("GATEWAY_ID environment variable not set");
    }

    @Test
    void countsEveryAuthenticatedInvocation() {
        givenAGatewaySessionWithNoTools();
        givenTheModelAnswers("Done.");

        controller.chat(Map.of("query", "a"), contextWith("Bearer token-abc"));
        controller.chat(Map.of("query", "b"), contextWith("Bearer token-abc"));

        assertThat(meterRegistry.counter("custom.agent.invocations", "agent", "order-management-agent").count())
                .isEqualTo(2.0d);
    }

    private void givenAGatewaySessionWithNoTools() {
        when(toolProvider.open("Bearer token-abc"))
                .thenReturn(new GatewaySession(mock(McpSyncClient.class), List.of()));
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

    private static AgentCoreContext contextWith(String authorization) {
        var headers = new HttpHeaders();
        headers.add("Authorization", authorization);
        return new AgentCoreContext(headers);
    }

    private static AgentCoreContext contextWithout() {
        return new AgentCoreContext(new HttpHeaders());
    }
}
