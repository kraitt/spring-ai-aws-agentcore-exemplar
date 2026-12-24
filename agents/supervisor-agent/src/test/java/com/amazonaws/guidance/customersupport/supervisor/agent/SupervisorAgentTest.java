package com.amazonaws.guidance.customersupport.supervisor.agent;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import com.amazonaws.guidance.customersupport.supervisor.prompt.SystemPromptTemplate;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeCognitoIdentityProviderClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeSsmClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeStsClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingChatModel;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingInterceptor;
import com.amazonaws.guidance.customersupport.supervisor.tools.AgentCoreToolContext;
import com.amazonaws.guidance.customersupport.supervisor.tools.OrderManagementTool;
import com.amazonaws.guidance.customersupport.supervisor.tools.PersonalizationTool;
import com.amazonaws.guidance.customersupport.supervisor.tools.ProductRecommendationTool;
import com.amazonaws.guidance.customersupport.supervisor.tools.SubAgentTool;
import com.amazonaws.guidance.customersupport.supervisor.tools.SubAgentToolSupport;
import com.amazonaws.guidance.customersupport.supervisor.tools.TroubleshootingTool;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreLongTermMemoryAdvisor;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreLongTermMemoryRetriever;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreLongTermMemoryStrategyType;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreMemory;
import org.springaicommunity.agentcore.memory.longterm.strategy.SemanticMemoryStrategyHandler;
import org.springaicommunity.agentcore.memory.shortterm.AgentCoreShortTermMemoryRepository;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Drives the agent against a real {@link ChatClient} built on a recording chat model, so the
 * system prompt is rendered, the advisors run, and the tool wiring is assembled exactly as it
 * is in production. The assertions then land on the request that reached the model, and on the
 * deltas that came back.
 */
class SupervisorAgentTest {

    private RecordingChatModel chatModel;

    private FakeCognitoIdentityProviderClient cognitoClient;

    private AgentCoreShortTermMemoryRepository memoryRepository;

    private AgentCoreLongTermMemoryRetriever longTermRetriever;

    private MeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        chatModel = new RecordingChatModel().answering("here is your answer");
        cognitoClient = new FakeCognitoIdentityProviderClient();
        memoryRepository = mock(AgentCoreShortTermMemoryRepository.class);
        when(memoryRepository.findByConversationId(anyString())).thenReturn(new ArrayList<>());
        longTermRetriever = mock(AgentCoreLongTermMemoryRetriever.class);
        when(longTermRetriever.searchMemories(anyString(), anyString(), anyString(), anyString(), anyInt(),
                anyString())).thenReturn(List.of());
        meterRegistry = new SimpleMeterRegistry();
    }

    /**
     * Stands in for the template Bedrock Prompt Management holds. The wording itself is the
     * CDK app's, and is checked there; what matters here is only that the customer this agent
     * resolved is the one the template is rendered with.
     */
    private static final SystemPromptTemplate SYSTEM_PROMPT = customer -> "You are helping " + customer + ".";

    private SupervisorAgent agent(List<SubAgentTool> tools) {
        return agent(tools, Optional.empty());
    }

    private SupervisorAgent agent(List<SubAgentTool> tools, Optional<AgentCoreMemory> agentCoreMemory) {
        return new SupervisorAgent(ChatClient.builder(chatModel), memoryRepository, agentCoreMemory, meterRegistry,
                new CognitoUserService(cognitoClient), SYSTEM_PROMPT, tools);
    }

    private SupervisorAgent agent() {
        return agent(List.of());
    }

    /**
     * The long term half of the memory module as the autoconfiguration assembles it, with one
     * retrieval advisor over a retriever that answers from {@link #longTermRecords} instead of
     * from AgentCore. The short term advisor the bean also carries is never read by the agent,
     * so it is a mock.
     */
    private Optional<AgentCoreMemory> longTermMemory() {
        var handler = SemanticMemoryStrategyHandler.builder()
                .strategyId("FactExtractor-abc123")
                .namespacePattern("/facts/{actorId}")
                .topK(3)
                .contextLabel("What you know about this customer")
                .build();
        var advisor = AgentCoreLongTermMemoryAdvisor.builder(longTermRetriever)
                .memoryStrategy(AgentCoreLongTermMemoryStrategyType.SEMANTIC)
                .handler(handler)
                .build();
        return Optional.of(new AgentCoreMemory(mock(MessageChatMemoryAdvisor.class), List.of(advisor)));
    }

    private static AgentCoreContext context(String authorization, String sessionId) {
        var headers = new HttpHeaders();
        if (authorization != null) {
            headers.add(AgentCoreHeaders.AUTHORIZATION, authorization);
        }
        if (sessionId != null) {
            headers.add(AgentCoreHeaders.SESSION_ID, sessionId);
        }
        return new AgentCoreContext(headers);
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }

    /** @return everything the agent streamed, joined back into one answer */
    private static String answer(SupervisorAgent agent, Map<String, Object> request, AgentCoreContext context) {
        return String.join("", agent.stream(request, context).collectList().block());
    }

    // --- the response ---------------------------------------------------------------------

    @Test
    void streamsTheModelsContent() {
        var result = answer(agent(), Map.of("prompt", "where is my order"), context("Bearer token", "session-1"));

        assertThat(result).isEqualTo("here is your answer");
    }

    /** The point of the change: text is emitted as the model produces it, not in one piece. */
    @Test
    void emitsOneDeltaPerChunkTheModelProduced() {
        chatModel.answeringInChunks("here ", "is your ", "answer");

        var deltas = agent().stream(Map.of("prompt", "where is my order"), context("Bearer token", "session-1"))
                .collectList()
                .block();

        assertThat(deltas).containsExactly("here ", "is your ", "answer");
    }

    @Test
    void passesThePromptFromTheRequestToTheModel() {
        answer(agent(), Map.of("prompt", "where is my order"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlyUserText()).isEqualTo("where is my order");
    }

    /**
     * Pins current behaviour, unchanged by streaming: the prompt defaults to the empty string
     * and {@code ChatClient.user} rejects that. Because the prompt is assembled eagerly, the
     * failure happens before any {@code Flux} is returned, so the caller gets an HTTP error
     * rather than a stream that opens and then reports an error frame.
     */
    @Test
    void failsOutrightWhenTheRequestCarriedNoPrompt() {
        var agent = agent();
        var context = context("Bearer token", "session-1");

        assertThatThrownBy(() -> agent.stream(Map.of(), context)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("text cannot be null or empty");
    }

    @Test
    void readsThePromptAsATextValueWhateverTypeTheRequestUsed() {
        answer(agent(), Map.of("prompt", 42), context("Bearer token", "session-1"));

        assertThat(chatModel.onlyUserText()).isEqualTo("42");
    }

    // --- naming the customer in the system prompt -----------------------------------------

    @Test
    void namesTheCustomerByFullNameAndCustomerId() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"), attribute("given_name", "Ada"),
                attribute("family_name", "Lovelace"));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlySystemText()).contains("helping Ada Lovelace (customer ID: CUST-1)");
    }

    @Test
    void namesTheCustomerByCustomerIdAloneWhenThePoolHoldsNoName() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlySystemText()).contains("helping customer CUST-1");
    }

    @Test
    void namesTheCustomerByNameAloneWhenThePoolHoldsNoCustomerId() {
        cognitoClient.answering("sub-1", attribute("given_name", "Ada"), attribute("family_name", "Lovelace"));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlySystemText()).contains("helping Ada Lovelace");
    }

    @Test
    void fallsBackToANeutralDescriptionWhenTheRequestCarriedNoToken() {
        answer(agent(), Map.of("prompt", "hello"), context(null, "session-1"));

        assertThat(chatModel.onlySystemText()).contains("helping a customer");
    }

    @Test
    void fallsBackToANeutralDescriptionWhenThePoolHoldsNeitherNameNorCustomerId() {
        cognitoClient.answering("sub-1", attribute("email", "ada@example.com"));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlySystemText()).contains("helping a customer");
    }

    /**
     * The rest of the template reaches the model untouched. What it says -- that the model must
     * not ask the customer to identify themselves, and which tools it may reach for -- is the
     * deployed prompt's business now, and is checked in {@code SupervisorSystemPromptTest} in
     * the CDK app.
     */
    @Test
    void sendsTheRenderedTemplateAsTheSystemPrompt() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlySystemText()).isEqualTo("You are helping customer CUST-1.");
    }

    // --- sub-agent tools ------------------------------------------------------------------

    /**
     * The four tool beans, wired to fakes so a tool call the model makes runs the real tool
     * all the way to the request it would have put on the wire.
     */
    private static List<SubAgentTool> subAgentTools(RecordingInterceptor interceptor) {
        var cognitoClient = new FakeCognitoIdentityProviderClient().answering("sub-1",
                AttributeType.builder().name("custom:customer_id").value("CUST-1").build());
        var ssmClient = new FakeSsmClient().withParameter("/order", "runtime-order")
                .withParameter("/personalization", "runtime-personalization")
                .withParameter("/product", "runtime-product")
                .withParameter("/troubleshoot", "runtime-troubleshoot");
        var support = new SubAgentToolSupport("eu-west-1", new CognitoUserService(cognitoClient), ssmClient,
                new FakeStsClient("123456789012"), RestClient.builder().requestInterceptor(interceptor));
        return List.of(new OrderManagementTool("/order", support), new PersonalizationTool("/personalization", support),
                new ProductRecommendationTool("/product", support), new TroubleshootingTool("/troubleshoot", support));
    }

    /**
     * Registration is checked by letting the model actually ask for each tool: every
     * {@link SubAgentTool} bean has to be reachable under the name the system prompt
     * advertises, and the tool has to come back with the sub-agent's answer.
     */
    @ParameterizedTest
    @CsvSource({ "findOrderDetails,-order", "findCustomerPreferences,-personalization",
            "findProductRecommendations,-product", "findTroubleshootingGuidance,-troubleshoot" })
    void letsTheModelReachEverySubAgentToolBean(String toolName, String sessionSuffix) {
        var interceptor = new RecordingInterceptor().responding(HttpStatus.OK, "the sub-agent answer");
        chatModel.thenRequestingTool(toolName, "{\"query\":\"where is my order\"}");

        answer(agent(subAgentTools(interceptor)), Map.of("prompt", "where is my order"),
                context("Bearer caller-token", "session-1"));

        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.SESSION_ID))
                .isEqualTo("session-1" + sessionSuffix);
    }

    /**
     * The whole point of {@link AgentCoreToolContext}: the caller's token reaches the tool
     * without ever being a tool argument the model could invent.
     */
    @Test
    void handsTheToolsTheInboundRequestContext() {
        var interceptor = new RecordingInterceptor().responding(HttpStatus.OK, "the sub-agent answer");
        chatModel.thenRequestingTool("findOrderDetails", "{\"query\":\"where is my order\"}");

        answer(agent(subAgentTools(interceptor)), Map.of("prompt", "where is my order"),
                context("Bearer caller-token", "session-1"));

        var request = interceptor.onlyRequest();
        assertThat(request.headers().getFirst(AgentCoreHeaders.AUTHORIZATION)).isEqualTo("Bearer caller-token");
        assertThat(request.body()).contains("\"customer_id\":\"CUST-1\"");
    }

    @Test
    void feedsTheToolResultBackToTheModelBeforeAnswering() {
        var interceptor = new RecordingInterceptor().responding(HttpStatus.OK, "the sub-agent answer");
        chatModel.thenRequestingTool("findOrderDetails", "{\"query\":\"where is my order\"}");

        var result = answer(agent(subAgentTools(interceptor)), Map.of("prompt", "where is my order"),
                context("Bearer caller-token", "session-1"));

        assertThat(chatModel.prompts()).hasSize(2);
        assertThat(result).isEqualTo("here is your answer");
    }

    // --- conversation memory ----------------------------------------------------------------

    @Test
    void continuesTheConversationTheSessionIdIdentifies() {
        when(memoryRepository.findByConversationId("session-1"))
                .thenReturn(new ArrayList<>(List.of(new UserMessage("what did I order last week"))));

        answer(agent(), Map.of("prompt", "and the one before"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText)
                .contains("what did I order last week");
    }

    @Test
    void fallsBackToTheDefaultConversationWhenTheRequestCarriedNoSession() {
        when(memoryRepository.findByConversationId("default"))
                .thenReturn(new ArrayList<>(List.of(new UserMessage("an earlier turn"))));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", null));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText).contains("an earlier turn");
    }

    @Test
    void fallsBackToTheDefaultConversationWhenTheSessionHeaderIsEmpty() {
        when(memoryRepository.findByConversationId("default"))
                .thenReturn(new ArrayList<>(List.of(new UserMessage("an earlier turn"))));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", ""));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText).contains("an earlier turn");
    }

    /**
     * The actor, not just the session, is what the conversation id carries. AgentCore files
     * every event under the actor and keys the long term namespaces by it, so a conversation
     * id of the session alone would give each session an actor of its own and leave nothing
     * to recall from the last one.
     */
    @Test
    void filesTheConversationUnderTheCustomerRatherThanTheSession() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));
        when(memoryRepository.findByConversationId("CUST-1:session-1"))
                .thenReturn(new ArrayList<>(List.of(new UserMessage("what I asked last week"))));

        answer(agent(), Map.of("prompt", "and since then"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText)
                .contains("what I asked last week");
    }

    /**
     * A caller the user pool could not put a customer id to keeps the session as the actor,
     * which holds their turns together for this session rather than pooling every
     * unidentified caller under one shared actor.
     */
    @Test
    void keepsTheSessionAsTheActorWhenTheRequestCarriedNoToken() {
        when(memoryRepository.findByConversationId("session-1"))
                .thenReturn(new ArrayList<>(List.of(new UserMessage("an earlier turn"))));

        answer(agent(), Map.of("prompt", "hello"), context(null, "session-1"));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText).contains("an earlier turn");
    }

    /** The user pool holding no customer id for them lands in the same place. */
    @Test
    void keepsTheSessionAsTheActorWhenThePoolHoldsNoCustomerId() {
        cognitoClient.answering("sub-1", attribute("given_name", "Ada"));
        when(memoryRepository.findByConversationId("session-1"))
                .thenReturn(new ArrayList<>(List.of(new UserMessage("an earlier turn"))));

        answer(agent(), Map.of("prompt", "hello"), context("Bearer token", "session-1"));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText).contains("an earlier turn");
    }

    // --- long term memory -----------------------------------------------------------------

    /**
     * What the module's retrieval advisors find is prepended to the system message, so the
     * model is told what earlier sessions established before it reads the current turn.
     */
    @Test
    void recallsWhatEarlierSessionsEstablishedAboutTheCustomer() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));
        when(longTermRetriever.searchMemories(anyString(), anyString(), anyString(), anyString(), anyInt(),
                anyString()))
                .thenReturn(List.of(new AgentCoreLongTermMemoryRetriever.MemoryRecord(
                        "rec-1", "Prefers delivery to the work address", 0.9)));

        answer(agent(List.of(), longTermMemory()), Map.of("prompt", "where will it go"),
                context("Bearer token", "session-1"));

        assertThat(chatModel.onlyPrompt().getInstructions()).extracting(Message::getText)
                .anySatisfy(text -> assertThat(text).contains("Prefers delivery to the work address"));
    }

    /**
     * The half of the actor fix that only long term memory notices: the namespaces are keyed
     * by actor, so searching under the session would search a namespace this customer's facts
     * were never written to.
     */
    @Test
    void searchesLongTermMemoryUnderTheCustomerNotTheSession() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));

        answer(agent(List.of(), longTermMemory()), Map.of("prompt", "where will it go"),
                context("Bearer token", "session-1"));

        verify(longTermRetriever).searchMemories(eq("FactExtractor-abc123"), eq("CUST-1"), eq("session-1"),
                eq("where will it go"), eq(3), eq("/facts/{actorId}"));
    }

    /**
     * A runtime that configured no strategy for the module to read gets no long term memory
     * bean at all, and the agent has to answer on short term memory alone rather than fail.
     */
    @Test
    void answersWithoutLongTermMemoryWhenTheRuntimeConfiguredNone() {
        var result = answer(agent(), Map.of("prompt", "where is my order"), context("Bearer token", "session-1"));

        assertThat(result).isEqualTo("here is your answer");
    }

    // --- images the model made up ------------------------------------------------------------

    /**
     * What Nova wrote into its answer when asked for a screenshot, verbatim: a data URL holding
     * a PNG header it memorised and nothing after it. The supervisor's model is never given an
     * image, so any image in its text is one of these.
     */
    private static final String INVENTED_SCREENSHOT = "![Screenshot of google.com](data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAF0AAAD6CAYAAAA9ySvjAAAAOXRFWHRTb2Z0d2FyZQBBZG9iZSBJbWFnZVJlYWR5ccllPAAAAyhpVFh0WE1M"
            + "OmNvbS5hZG9iZS54bXAAAAAAADw/eHBhY2tldCBiZWdpbj0i77u/Ig==)";

    /** Streamed the way a real model streams it: the image split across several deltas. */
    private void answeringWithAnInventedScreenshot() {
        chatModel.answeringInChunks("Here is the screenshot for your reference:\n\n",
                INVENTED_SCREENSHOT.substring(0, 40), INVENTED_SCREENSHOT.substring(40, 120),
                INVENTED_SCREENSHOT.substring(120), "\n\nIf you have any further questions, let me know!");
    }

    @Test
    void takesAnImageTheModelMadeUpOutOfItsAnswer() {
        answeringWithAnInventedScreenshot();

        var result = answer(agent(), Map.of("prompt", "Open google.com and take a screenshot"),
                context("Bearer token", "session-1"));

        assertThat(result).isEqualTo(
                "Here is the screenshot for your reference:\n\n\nIf you have any further questions, let me know!");
    }

    /**
     * The half that turned one bad answer into every later one. Memory keeps the turn's text but
     * not the tool call behind it, so an invented image left in a stored answer is copied into
     * the next screenshot request's answer instead of the tool being called.
     */
    @Test
    void keepsAnImageTheModelMadeUpOutOfTheConversationsMemory() {
        answeringWithAnInventedScreenshot();

        answer(agent(), Map.of("prompt", "Open google.com and take a screenshot"),
                context("Bearer token", "session-1"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Message>> saved = ArgumentCaptor.forClass(List.class);
        verify(memoryRepository, atLeastOnce()).saveAll(eq("session-1"), saved.capture());
        assertThat(saved.getAllValues().stream().flatMap(List::stream)
                .filter(message -> message.getMessageType() == MessageType.ASSISTANT)
                .map(Message::getText))
                .containsExactly(
                        "Here is the screenshot for your reference:\n\n\nIf you have any further questions, let me know!");
    }

    @Test
    void takesOutAnInventedImageWrittenOnTheSameLineAsTheText() {
        chatModel.answeringInChunks("Here it is:", INVENTED_SCREENSHOT, " Anything else?");

        var result = answer(agent(), Map.of("prompt", "screenshot google.com"), context("Bearer token", "session-1"));

        assertThat(result).isEqualTo("Here it is: Anything else?");
    }

    /** Only a data URL is invented by definition; an exclamation mark or a linked image is not. */
    @Test
    void leavesExclamationMarksAndLinkedImagesAlone() {
        chatModel.answeringInChunks("Great!", " Here is our logo: ![logo](https://example.com/logo.png)", " Enjoy!");

        var result = answer(agent(), Map.of("prompt", "show me your logo"), context("Bearer token", "session-1"));

        assertThat(result).isEqualTo("Great! Here is our logo: ![logo](https://example.com/logo.png) Enjoy!");
    }

    // --- metrics ------------------------------------------------------------------------------

    /**
     * Counted on subscription rather than on the call, so the meter tracks streams that
     * actually started rather than {@code Flux} objects that were built.
     */
    @Test
    void countsEveryInvocation() {
        var agent = agent();

        answer(agent, Map.of("prompt", "one"), context("Bearer token", "session-1"));
        answer(agent, Map.of("prompt", "two"), context("Bearer token", "session-1"));

        assertThat(meterRegistry.get("custom.agent.invocations").tag("agent", "observability-demo").counter().count())
                .isEqualTo(2.0);
    }

    @Test
    void doesNotCountAnInvocationNobodySubscribedTo() {
        agent().stream(Map.of("prompt", "one"), context("Bearer token", "session-1"));

        assertThat(meterRegistry.get("custom.agent.invocations").counter().count()).isEqualTo(0.0);
    }

    @Test
    void registersTheInvocationCounterWhenTheAgentIsBuilt() {
        agent();

        assertThat(meterRegistry.find("custom.agent.invocations").counter()).isNotNull();
    }
}
