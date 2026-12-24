package com.amazonaws.guidance.customersupport.troubleshooting.agent;

import com.amazonaws.guidance.customersupport.troubleshooting.prompt.SystemPromptTemplate;
import com.amazonaws.guidance.customersupport.troubleshooting.tools.GatewaySession;
import com.amazonaws.guidance.customersupport.troubleshooting.tools.GatewayToolProvider;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.client.McpSyncClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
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

class TroubleshootingAgentControllerTest {

    /** Stands in for the deployed wording, which {@code SpecialistSystemPromptsTest} in the CDK app covers. */
    private static final SystemPromptTemplate SYSTEM_PROMPT = customer -> "You are serving customer '%s'.".formatted(customer);

    private final ChatModel chatModel = mock(ChatModel.class);

    private final GatewayToolProvider toolProvider = mock(GatewayToolProvider.class);

    private final ChatMemoryRepository memoryRepository = new InMemoryChatMemoryRepository();

    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

    private TroubleshootingAgentController controller;

    @BeforeEach
    void setUp() {
        // ChatClient reads the model's options on every request and mutates them onto the
        // prompt, so a bare mock returning null is not enough to get through a call.
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        controller = new TroubleshootingAgentController(ChatClient.builder(chatModel), memoryRepository, toolProvider,
                SYSTEM_PROMPT, meterRegistry);
    }

    @Test
    void refusesToActWithoutASessionId() {
        var response = controller.chat(Map.of("query", "my headphones won't pair", "customer_id", "cust007"),
                contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response", "Error: session_id is required for troubleshooting agent");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void refusesToActWithoutACustomerId() {
        var response = controller.chat(Map.of("query", "my headphones won't pair", "session_id", "sess-1"),
                contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response", "Error: customer_id is required for troubleshooting agent");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void refusesToActWithoutAnAuthorizationHeader() {
        var response = controller.chat(request(), contextWithout());

        assertThat(response).containsEntry("response",
                "Error: No Authorization header found. Cannot authenticate with Gateway.");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void fallsBackToTheTokenInThePayloadWhenTheHeaderWasStripped() {
        givenAGatewaySessionFor("Bearer token-from-body");
        givenTheModelAnswers("TROUBLESHOOTING STEPS: 1. Re-pair the device.");

        var response = controller.chat(Map.of(
                "query", "my headphones won't pair",
                "customer_id", "cust007",
                "session_id", "sess-1",
                "jwt_token", "Bearer token-from-body"), contextWithout());

        assertThat(response).containsEntry("response", "TROUBLESHOOTING STEPS: 1. Re-pair the device.");
    }

    @Test
    void namesTheCustomerInTheSystemPromptAndPassesTheQueryThrough() {
        givenAGatewaySessionFor("Bearer token-abc");
        givenTheModelAnswers("TROUBLESHOOTING STEPS: 1. Re-pair the device.");

        var response = controller.chat(request(), contextWith("Bearer token-abc"));

        assertThat(response).containsEntry("response", "TROUBLESHOOTING STEPS: 1. Re-pair the device.");

        var prompt = capturePrompt();
        String system = prompt.getInstructions().getFirst().getText();
        assertThat(system).isEqualTo("You are serving customer 'cust007'.");
        assertThat(prompt.getInstructions().getLast().getText()).isEqualTo("my headphones won't pair");
    }

    @Test
    void keepsHistoryUnderTheCustomerAndSessionAgentCoreMemoryPartitionsOn() {
        givenAGatewaySessionFor("Bearer token-abc");
        givenTheModelAnswers("Try re-pairing the device.");

        controller.chat(request(), contextWith("Bearer token-abc"));

        assertThat(memoryRepository.findConversationIds()).containsExactly("cust007:sess-1");
        List<Message> stored = memoryRepository.findByConversationId("cust007:sess-1");
        assertThat(stored).extracting(Message::getText)
                .containsExactly("my headphones won't pair", "Try re-pairing the device.");
    }

    @Test
    void repliesFromTheSameSessionShareAConversation() {
        givenAGatewaySessionFor("Bearer token-abc");
        givenTheModelAnswers("Noted.");

        // Troubleshooting is iterative: the follow-up has to see the step already suggested
        controller.chat(request(), contextWith("Bearer token-abc"));
        controller.chat(request(), contextWith("Bearer token-abc"));

        assertThat(memoryRepository.findConversationIds()).containsExactly("cust007:sess-1");
        assertThat(memoryRepository.findByConversationId("cust007:sess-1")).hasSize(4);
    }

    @Test
    void separateCustomersNeverShareAConversation() {
        givenAGatewaySessionFor("Bearer token-abc");
        givenTheModelAnswers("Noted.");

        controller.chat(request(), contextWith("Bearer token-abc"));
        controller.chat(Map.of("query", "my headphones won't pair", "customer_id", "cust008", "session_id", "sess-1"),
                contextWith("Bearer token-abc"));

        assertThat(memoryRepository.findConversationIds())
                .containsExactlyInAnyOrder("cust007:sess-1", "cust008:sess-1");
    }

    @Test
    void reportsAGatewayFailureInsteadOfThrowing() {
        when(toolProvider.open("Bearer token-abc"))
                .thenThrow(new IllegalStateException("GATEWAY_ID environment variable not set"));

        var response = controller.chat(request(), contextWith("Bearer token-abc"));

        assertThat(response.get("response").toString())
                .startsWith("Unable to answer the troubleshooting request: ")
                .contains("GATEWAY_ID environment variable not set");
    }

    @Test
    void countsEveryAuthenticatedInvocation() {
        givenAGatewaySessionFor("Bearer token-abc");
        givenTheModelAnswers("Done.");

        controller.chat(request(), contextWith("Bearer token-abc"));
        controller.chat(request(), contextWith("Bearer token-abc"));

        assertThat(meterRegistry.counter("custom.agent.invocations", "agent", "troubleshooting-agent").count())
                .isEqualTo(2.0d);
    }

    @Test
    void doesNotCountRequestsItTurnsAwayBeforeReachingTheGateway() {
        controller.chat(Map.of("query", "my headphones won't pair"), contextWith("Bearer token-abc"));

        assertThat(meterRegistry.counter("custom.agent.invocations", "agent", "troubleshooting-agent").count())
                .isZero();
    }

    private static Map<String, Object> request() {
        return Map.of("query", "my headphones won't pair", "customer_id", "cust007", "session_id", "sess-1");
    }

    private void givenAGatewaySessionFor(String token) {
        when(toolProvider.open(token)).thenReturn(new GatewaySession(mock(McpSyncClient.class), List.of()));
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
