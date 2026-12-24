package com.amazonaws.guidance.customersupport.productrecommendation.agent;

import com.amazonaws.guidance.customersupport.productrecommendation.prompt.SystemPrompt;
import com.amazonaws.guidance.customersupport.productrecommendation.tools.GatewayToolProvider;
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
 * Recommends technology products by blending paid placements with data-driven picks.
 *
 * <p>
 * The agent holds no tools of its own. Every invocation opens sessions to the sponsored and
 * organic AgentCore Gateways as the customer being served, asks them what tools they have,
 * and hands those to the model for the length of one call. Nothing is remembered between
 * calls: a product search is answered from the catalogue each time.
 */
@RestController
public class ProductRecommendationAgentController {

    private static final Logger logger = LoggerFactory.getLogger(ProductRecommendationAgentController.class);

    /**
     * Returned when the request carried no bearer token. The gateways are the only source of
     * catalogue data this agent has and they will not answer without one, so there is nothing
     * to ask the model.
     */
    private static final String NO_TOKEN_ERROR =
            "Error: No Authorization header found. Cannot authenticate with Gateway.";

    /** Prefix on every failure this agent returns, so the supervisor's model sees one shape. */
    private static final String FAILURE_PREFIX = "Unable to generate recommendations: ";

    private final ChatClient chatClient;

    private final GatewayToolProvider toolProvider;

    private final SystemPrompt systemPrompt;

    private final Counter invocationCounter;

    public ProductRecommendationAgentController(ChatClient.Builder chatClientBuilder,
            final GatewayToolProvider toolProvider,
            final SystemPrompt systemPrompt, final MeterRegistry meterRegistry) {
        this.chatClient = chatClientBuilder.build();
        this.toolProvider = toolProvider;
        this.systemPrompt = systemPrompt;
        this.invocationCounter = Counter.builder("custom.agent.invocations")
                .description("Number of agent invocations")
                .tag("agent", "product-recommendation-agent")
                .register(meterRegistry);
    }

    /**
     * Answers one recommendation request on behalf of the customer the request was
     * authenticated as.
     * <p>
     * Failures are returned rather than thrown. The caller is the supervisor's model deciding
     * what to say next, and a message it can read beats a stack trace it cannot.
     * @param request the supervisor's payload: {@code query} (or {@code prompt}),
     * {@code customer_id}, {@code session_id}
     * @param context the inbound AgentCore request, carrying the customer's bearer token
     * @return a single {@code response} entry holding the recommendations, or an explanation
     * of why there are none
     */
    @AgentCoreInvocation
    public Map<String, Object> chat(Map<String, Object> request, AgentCoreContext context) {
        String query = query(request);
        String customerId = text(request.get("customer_id"));
        String sessionId = text(request.get("session_id"));

        logger.info("ProductRecommendationAgent starting for customer {} in session {}", customerId, sessionId);

        if (customerId == null) {
            logger.error("Missing customer_id in request");
            return Map.of("response", "Error: customer_id is required for product recommendation agent");
        }
        if (sessionId == null) {
            logger.error("Missing session_id in request");
            return Map.of("response", "Error: session_id is required for product recommendation agent");
        }

        String token = context.getHeader(AgentCoreHeaders.AUTHORIZATION);
        if (token == null || token.isBlank()) {
            logger.error("Request carried no Authorization header; the gateways cannot be reached");
            return Map.of("response", NO_TOKEN_ERROR);
        }

        this.invocationCounter.increment();

        try (var session = toolProvider.open(token)) {
            String response = this.chatClient.prompt()
                    .system(this.systemPrompt.text())
                    .user(query)
                    .tools(session.toolCallbacks())
                    .call()
                    .content();
            return Map.of("response", response != null ? response : "");
        }
        catch (RuntimeException ex) {
            logger.error("Could not answer the product recommendation request", ex);
            return Map.of("response", FAILURE_PREFIX + ex.getMessage());
        }
    }

    /**
     * Reads the customer's question, accepting either key the supervisor might send.
     * @return the query, or an empty string when neither key carried one
     */
    static String query(Map<String, Object> request) {
        String query = text(request.get("query"));
        if (query != null) {
            return query;
        }
        // "prompt" is what the supervisor's earlier payloads used; still accepted so an older
        // supervisor talking to this runtime keeps working.
        String prompt = text(request.get("prompt"));
        return prompt != null ? prompt : "";
    }

    /** @return the value as text, or null when it is absent or blank */
    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? null : text;
    }
}
