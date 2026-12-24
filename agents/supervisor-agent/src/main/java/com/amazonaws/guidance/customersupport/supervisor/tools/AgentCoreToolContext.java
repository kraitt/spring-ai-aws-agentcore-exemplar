package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springframework.ai.chat.model.ToolContext;

import java.util.Map;
import java.util.Optional;

/**
 * Carries the {@link AgentCoreContext} of the invocation being served through Spring AI's
 * {@link ToolContext} and into the sub-agent tools.
 *
 * <p>
 * The tools need the caller's bearer token and session id to invoke sub-agent runtimes on
 * the customer's behalf, and those only exist on the inbound AgentCore request. They cannot
 * be tool arguments: everything a tool declares as a parameter becomes part of the JSON
 * schema handed to the model, which would leave the model inventing a token. Spring AI
 * treats a {@link ToolContext} parameter as the exception, passing it straight through
 * without advertising it, so that is the seam the request context travels down.
 */
public final class AgentCoreToolContext {

    /** Key the {@link AgentCoreContext} is filed under in the tool context map. */
    private static final String CONTEXT_KEY = "agentCoreContext";

    private AgentCoreToolContext() {
    }

    /**
     * Builds the tool context to attach to a chat request.
     * @param context the context of the AgentCore invocation being served
     * @return a map to pass to
     * {@link org.springframework.ai.chat.client.ChatClient.ChatClientRequestSpec#toolContext(Map)}
     */
    public static Map<String, Object> of(AgentCoreContext context) {
        return Map.of(CONTEXT_KEY, context);
    }

    /**
     * Reads the AgentCore context back out inside a tool.
     * @param toolContext the context Spring AI passed to the tool method
     * @return the context of the invocation being served, or empty when the chat request
     * did not carry one
     */
    public static Optional<AgentCoreContext> from(ToolContext toolContext) {
        if (toolContext == null) {
            return Optional.empty();
        }
        Object context = toolContext.getContext().get(CONTEXT_KEY);
        return (context instanceof AgentCoreContext agentCoreContext) ? Optional.of(agentCoreContext)
                : Optional.empty();
    }

}
