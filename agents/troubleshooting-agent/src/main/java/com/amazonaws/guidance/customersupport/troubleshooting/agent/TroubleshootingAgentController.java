package com.amazonaws.guidance.customersupport.troubleshooting.agent;

import com.amazonaws.guidance.customersupport.troubleshooting.prompt.SystemPromptTemplate;
import com.amazonaws.guidance.customersupport.troubleshooting.tools.GatewayToolProvider;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import reactor.core.scheduler.Schedulers;

/**
 * Talks a customer through a product problem using the troubleshooting knowledge base.
 *
 * <p>
 * The agent holds no tools of its own. Every invocation opens a session to the AgentCore
 * Gateway as the customer being served, asks it what tools it has, and hands those to the
 * model for the length of one call.
 *
 * <p>
 * Conversation history is kept in AgentCore short term memory, partitioned by customer and
 * session. Troubleshooting is inherently iterative — the customer comes back to say whether
 * a step worked — so the earlier turns have to survive between invocations. Only short term
 * memory is used: no retrieval config is set on the session, so nothing is ever recalled from
 * long term memory.
 */
@RestController
public class TroubleshootingAgentController {

    private static final Logger logger = LoggerFactory.getLogger(TroubleshootingAgentController.class);

    /** Number of turns kept in the window handed back to the model. */
    private static final int MAX_MEMORY_MESSAGES = 20;

    private static final String MISSING_SESSION_ERROR = "Error: session_id is required for troubleshooting agent";

    private static final String MISSING_CUSTOMER_ERROR = "Error: customer_id is required for troubleshooting agent";

    /**
     * Returned when the request carried no bearer token. The knowledge base behind the
     * gateway is the only source of guidance this agent is allowed to use, and the prompt
     * forbids inventing steps without it, so there is nothing to ask the model.
     */
    private static final String NO_TOKEN_ERROR =
            "Error: No Authorization header found. Cannot authenticate with Gateway.";

    /** Prefix on every failure this agent returns, so the supervisor's model sees one shape. */
    private static final String FAILURE_PREFIX = "Unable to answer the troubleshooting request: ";

    private final ChatClient chatClient;

    private final ChatMemory chatMemory;

    private final GatewayToolProvider toolProvider;

    private final SystemPromptTemplate systemPromptTemplate;

    private final Counter invocationCounter;

    public TroubleshootingAgentController(ChatClient.Builder chatClientBuilder,
            final ChatMemoryRepository memoryRepository, final GatewayToolProvider toolProvider,
            final SystemPromptTemplate systemPromptTemplate, final MeterRegistry meterRegistry) {
        this.chatClient = chatClientBuilder.build();
        this.chatMemory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(memoryRepository)
                .maxMessages(MAX_MEMORY_MESSAGES)
                .build();
        this.toolProvider = toolProvider;
        this.systemPromptTemplate = systemPromptTemplate;
        this.invocationCounter = Counter.builder("custom.agent.invocations")
                .description("Number of agent invocations")
                .tag("agent", "troubleshooting-agent")
                .register(meterRegistry);
    }

    /**
     * Answers one troubleshooting question on behalf of the customer the request was
     * authenticated as.
     * <p>
     * Failures are returned rather than thrown. The caller is the supervisor's model deciding
     * what to say next, and a message it can read beats a stack trace it cannot.
     * @param request the supervisor's payload: {@code query}, {@code customer_id},
     * {@code session_id}, {@code jwt_token}
     * @param context the inbound AgentCore request, carrying the customer's bearer token
     * @return a single {@code response} entry holding the answer, or an explanation of why
     * there is none
     */
    @AgentCoreInvocation
    public Map<String, Object> chat(Map<String, Object> request, AgentCoreContext context) {
        String query = text(request.get("query"), "");
        String customerId = text(request.get("customer_id"), null);
        String sessionId = text(request.get("session_id"), null);

        logger.info("TroubleshootingAgent starting for customer {} in session {}", customerId, sessionId);

        if (isBlank(sessionId)) {
            logger.error("Request carried no session_id; conversation history cannot be partitioned");
            return Map.of("response", MISSING_SESSION_ERROR);
        }
        if (isBlank(customerId)) {
            logger.error("Request carried no customer_id; the gateway tools have no one to look up");
            return Map.of("response", MISSING_CUSTOMER_ERROR);
        }

        String token = resolveToken(request, context);
        if (token == null) {
            logger.error("Request carried no Authorization header; the gateway cannot be reached");
            return Map.of("response", NO_TOKEN_ERROR);
        }

        this.invocationCounter.increment();

        try (var session = toolProvider.open(token)) {
            String response = this.chatClient.prompt()
                    // Built per request rather than as a builder default: the prompt names the
                    // customer, and that differs from one invocation to the next.
                    .system(this.systemPromptTemplate.render(customerId))
                    .user(query)
                    .tools(session.toolCallbacks())
                    .advisors(MessageChatMemoryAdvisor.builder(this.chatMemory)
                            // The same scheduler the builder would default to, named here
                            // rather than inherited. The default lives in a static field on
                            // the BaseAdvisor interface, and a GraalVM native image leaves
                            // that field null, which fails every request with "scheduler
                            // cannot be null" while the agent still reports healthy.
                            .scheduler(Schedulers.boundedElastic())
                            .build())
                    // Without this the advisor has no conversation to read or write and fails
                    // the call outright, so every request would come back as a failure.
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId(customerId, sessionId)))
                    .call()
                    .content();
            return Map.of("response", response != null ? response : "");
        }
        catch (RuntimeException ex) {
            logger.error("Could not answer the troubleshooting request", ex);
            return Map.of("response", FAILURE_PREFIX + ex.getMessage());
        }
    }

    /**
     * Keys the conversation the way AgentCore short term memory partitions it.
     * <p>
     * {@code AgentCoreShortTermMemoryRepository} splits the Spring AI conversation id on
     * {@code :} into the actor and session it stores events under, so pairing the customer
     * with the session here gives the store the {@code actor_id}/{@code session_id} split it
     * partitions on.
     * @return the conversation id to store this invocation's turns under
     */
    static String conversationId(String customerId, String sessionId) {
        return customerId + ":" + sessionId;
    }

    /**
     * Finds the caller's bearer token.
     * <p>
     * The {@code Authorization} header is the intended source, but the AgentCore runtime only
     * forwards it while the header sits on the runtime's allowlist, which a redeploy can
     * drop. The supervisor repeats the token in the payload for exactly that case, so it is
     * used as a fallback rather than failing the request.
     * @return the token, or null when neither carried one
     */
    private static String resolveToken(Map<String, Object> request, AgentCoreContext context) {
        String header = context.getHeader(AgentCoreHeaders.AUTHORIZATION);
        if (!isBlank(header)) {
            return header;
        }
        String fromPayload = text(request.get("jwt_token"), null);
        if (!isBlank(fromPayload)) {
            logger.warn("No Authorization header on the request; falling back to the jwt_token in the payload");
            return fromPayload;
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String text(Object value, String fallback) {
        return value != null ? String.valueOf(value) : fallback;
    }
}
