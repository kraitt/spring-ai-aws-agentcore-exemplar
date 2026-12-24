package com.amazonaws.guidance.customersupport.supervisor.tools;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.UUID;

/**
 * Base class for the tools that hand a query to one of the specialised sub-agents.
 *
 * <p>
 * Every sub-agent is invoked the same way — resolve the customer from the caller's bearer
 * token, look the runtime up in Parameter Store, and POST to the AgentCore data plane under a
 * session namespaced to that sub-agent — so that sequence lives here once. A subclass
 * supplies a {@link Descriptor} and a single {@code @Tool} annotated method that delegates to
 * {@link #invoke}.
 *
 * <p>
 * The {@code @Tool} method has to be declared on the subclass rather than inherited from
 * here: Spring AI derives one tool definition per annotated method, so a single inherited
 * method would give the model one tool for all four sub-agents.
 */
public abstract class SubAgentTool {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final SubAgentToolSupport support;

    private final Descriptor descriptor;

    protected SubAgentTool(final SubAgentToolSupport support, final Descriptor descriptor) {
        this.support = support;
        this.descriptor = descriptor;
        logger.info("{} tool invoking runtimes in region {}", descriptor.agentName(), support.region());
    }

    /**
     * Identifies one sub-agent: everything that differs between the tools that front them.
     *
     * @param agentName the sub-agent's name as it appears in log messages
     * @param failurePrefix prefix every failure this tool returns shares, so the model sees
     * one recognisable shape for them
     * @param sessionSuffix appended to the supervisor's session id before it is passed on, so
     * the sub-agent's short term memory lives in its own namespace rather than sharing the
     * supervisor's
     * @param runtimeIdEnvironmentVariable name of the environment variable the CDK stack sets
     * to {@code runtimeIdParameterName}, reported when it is missing
     * @param runtimeIdParameterName name of the Parameter Store parameter holding the
     * sub-agent's runtime id; empty when the agent is running outside the CDK stack
     */
    public record Descriptor(String agentName, String failurePrefix, String sessionSuffix,
            String runtimeIdEnvironmentVariable, String runtimeIdParameterName) {
    }

    /**
     * Passes a query to the sub-agent on behalf of the customer the current request was
     * authenticated as.
     * <p>
     * Failures are returned rather than thrown: the caller is a model deciding what to say
     * next, and a message it can read and act on is more useful to it than an exception that
     * aborts the turn.
     * @param query the query to hand to the sub-agent
     * @param toolContext the context Spring AI passed to the tool method, carrying the
     * inbound AgentCore request
     * @return the sub-agent's response, or a message starting with the descriptor's failure
     * prefix explaining why there is none
     */
    protected final String invoke(String query, ToolContext toolContext) {
        logger.info("query = {}", query);

        var context = AgentCoreToolContext.from(toolContext).orElse(null);
        if (context == null) {
            logger.error("Chat request carried no AgentCore context; the tool cannot authenticate as the customer");
            return descriptor.failurePrefix() + "Request context not available";
        }

        var token = context.getHeader(AgentCoreHeaders.AUTHORIZATION);
        if (token == null || token.isBlank()) {
            return descriptor.failurePrefix() + "Authentication token not available";
        }

        final String customerId;
        final String runtimeId;
        try {
            customerId = support.resolveCustomerId(token).orElse(null);
            if (customerId == null) {
                return descriptor.failurePrefix() + "Customer ID not available";
            }
            runtimeId = resolveRuntimeId();
        }
        catch (RuntimeException ex) {
            logger.error("Could not resolve the {} runtime id", descriptor.agentName(), ex);
            return descriptor.failurePrefix() + ex.getMessage();
        }

        var sessionId = resolveSessionId(context);

        try {
            var body = support.invokeRuntime(runtimeId, sessionId, token,
                    new InvocationRequest(query, customerId, sessionId, token));
            return onSubAgentResponse(context.getHeader(AgentCoreHeaders.SESSION_ID), body);
        }
        catch (RestClientResponseException ex) {
            logger.error("{} runtime {} answered {}", descriptor.agentName(), runtimeId, ex.getStatusCode(), ex);
            return descriptor.failurePrefix() + "HTTP " + ex.getStatusCode().value() + ": "
                    + ex.getResponseBodyAsString();
        }
        catch (RestClientException ex) {
            logger.error("Could not reach the {} runtime {}", descriptor.agentName(), runtimeId, ex);
            return descriptor.failurePrefix() + ex.getMessage();
        }
    }

    /**
     * Last chance to change what the model is told, before the sub-agent's answer becomes part
     * of the conversation.
     * <p>
     * Handing the body straight through is right for a sub-agent that answers in prose, which
     * is all of them but one: {@link BrowserTool} overrides this to take the captured image out
     * of the answer, because a base64 PNG in the model's context costs a great deal and says
     * nothing. Subclasses that override it are returning what the model reads, so they must not
     * throw -- a failure here would abort a turn the sub-agent had already answered.
     * @param supervisorSessionId the session the customer's request arrived on, <em>not</em>
     * the namespaced one the sub-agent was invoked under; null or blank when the request
     * carried none
     * @param body the sub-agent's response body, exactly as it came back
     * @return what to tell the model
     */
    protected String onSubAgentResponse(String supervisorSessionId, String body) {
        return body;
    }

    /**
     * The payload the sub-agent entrypoints read. The field names are the snake case ones
     * those agents expect, which is why they are spelled out rather than left to Jackson's
     * default naming.
     *
     * @param jwtToken the caller's bearer token, repeated in the body because the AgentCore
     * runtime does not pass the {@code Authorization} header through to the agent on every
     * path
     */
    private record InvocationRequest(@JsonProperty("query") String query,
            @JsonProperty("customer_id") String customerId, @JsonProperty("session_id") String sessionId,
            @JsonProperty("jwt_token") String jwtToken) {
    }

    /**
     * Derives the session id to invoke the sub-agent under from the supervisor's own.
     * @return the supervisor's session id with the descriptor's suffix, or a fresh id with
     * that suffix when the request carried no session
     */
    private String resolveSessionId(AgentCoreContext context) {
        var sessionId = context.getHeader(AgentCoreHeaders.SESSION_ID);
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = UUID.randomUUID().toString();
        }
        return sessionId + descriptor.sessionSuffix();
    }

    /**
     * Reads the sub-agent's runtime id from Parameter Store.
     * @return the runtime id published by the CDK stack
     * @throws IllegalStateException when the parameter name was not supplied on the
     * environment
     */
    private String resolveRuntimeId() {
        if (descriptor.runtimeIdParameterName().isBlank()) {
            throw new IllegalStateException(
                    descriptor.runtimeIdEnvironmentVariable() + " environment variable not set");
        }
        return support.resolveRuntimeId(descriptor.runtimeIdParameterName());
    }

}
