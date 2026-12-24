package com.amazonaws.guidance.customersupport.ordermanagement.agent;

import com.amazonaws.guidance.customersupport.ordermanagement.prompt.SystemPromptTemplate;
import com.amazonaws.guidance.customersupport.ordermanagement.tools.GatewayToolProvider;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Answers order and inventory questions for one customer at a time.
 *
 * <p>
 * The agent holds no tools of its own. Every invocation opens a session to the AgentCore
 * Gateway as the customer being served, asks it what tools it has, and hands those to the
 * model for the length of one call.
 */
@RestController
public class OrderManagementAgentController {

    private static final Logger logger = LoggerFactory.getLogger(OrderManagementAgentController.class);

    /**
     * Returned when the request carried no bearer token. The gateway is the only source of
     * data this agent has and it will not answer without one, so there is nothing to ask the
     * model.
     */
    private static final String NO_TOKEN_ERROR =
            "Error: No Authorization header found. Cannot authenticate with Gateway.";

    /** Prefix on every failure this agent returns, so the supervisor's model sees one shape. */
    private static final String FAILURE_PREFIX = "Unable to answer the order management request: ";

    private final ChatClient chatClient;

    private final GatewayToolProvider toolProvider;

    private final SystemPromptTemplate systemPromptTemplate;

    private final Counter invocationCounter;

    public OrderManagementAgentController(ChatClient.Builder chatClientBuilder,
            final GatewayToolProvider toolProvider,
            final SystemPromptTemplate systemPromptTemplate, final MeterRegistry meterRegistry) {
        this.chatClient = chatClientBuilder.build();
        this.toolProvider = toolProvider;
        this.systemPromptTemplate = systemPromptTemplate;
        this.invocationCounter = Counter.builder("custom.agent.invocations")
                .description("Number of agent invocations")
                .tag("agent", "order-management-agent")
                .register(meterRegistry);
    }

    /**
     * Answers one question on behalf of the customer the request was authenticated as.
     * <p>
     * Failures are returned rather than thrown. The caller is the supervisor's model deciding
     * what to say next, and a message it can read beats a stack trace it cannot.
     * @param request the supervisor's payload: {@code query}, {@code customer_id},
     * {@code session_id}
     * @param context the inbound AgentCore request, carrying the customer's bearer token
     * @return a single {@code response} entry holding the answer, or an explanation of why
     * there is none
     */
    @AgentCoreInvocation
    public Map<String, Object> chat(Map<String, Object> request, AgentCoreContext context) {
        String query = text(request.get("query"), "");
        String customerId = text(request.get("customer_id"), null);
        String sessionId = text(request.get("session_id"), null);

        logger.info("OrderManagementAgent starting for customer {} in session {}", customerId, sessionId);

        String token = context.getHeader(AgentCoreHeaders.AUTHORIZATION);
        if (token == null || token.isBlank()) {
            logger.error("Request carried no Authorization header; the gateway cannot be reached");
            return Map.of("response", NO_TOKEN_ERROR);
        }

        this.invocationCounter.increment();

        try (var session = toolProvider.open(token)) {
            String response = this.chatClient.prompt()
                    // Built per request rather than as a builder default: the prompt names the
                    // customer, and that differs from one invocation to the next.
                    .system(this.systemPromptTemplate.render(customerId != null ? customerId : "unknown"))
                    .user(conversationContext(customerId, sessionId, query)).tools(session.toolCallbacks())
                    .call()
                    .content();
            return Map.of("response", response != null ? response : "");
        }
        catch (RuntimeException ex) {
            logger.error("Could not answer the order management request", ex);
            return Map.of("response", FAILURE_PREFIX + ex.getMessage());
        }
    }

    /**
     * Frames the customer's question so the model sees the same input for the same request.
     * @return the query, prefixed with the customer and session when they are known
     */
    static String conversationContext(String customerId, String sessionId, String query) {
        String framed = (customerId == null || customerId.isBlank()) ? query
                : "Customer " + customerId + ": " + query;
        return (sessionId == null || sessionId.isBlank()) ? framed : "[Session: " + sessionId + "] " + framed;
    }

    private static String text(Object value, String fallback) {
        return value != null ? String.valueOf(value) : fallback;
    }
}
