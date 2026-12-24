package com.amazonaws.guidance.customersupport.supervisor.prompt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptRequest;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptResponse;
import software.amazon.awssdk.services.bedrockagent.model.PromptVariant;

import java.util.List;

/**
 * The system prompt as Bedrock Prompt Management holds it.
 *
 * <p>
 * Read once, when the bean is built, and held for the life of the process. The version the CDK
 * stack pins is an immutable snapshot, so re-reading it per request would buy nothing and put a
 * control-plane call on the path of every customer turn. The cost of caching is that a prompt
 * edited in the console reaches a running agent only when it restarts - which for a pinned
 * version is already true, since a new version is what an edit produces.
 *
 * <p>
 * Reading eagerly also means a missing prompt, a missing {@code bedrock:GetPrompt} permission,
 * or a prompt whose shape this class cannot read fails the agent at startup, where AgentCore
 * Runtime reports it, rather than turning every invocation into a 500 behind a healthy
 * {@code /ping}.
 */
public class BedrockSystemPromptTemplate implements SystemPromptTemplate {

    /**
     * The placeholder the deployed template leaves for the customer.
     *
     * <p>
     * This is Prompt Management's own variable syntax, but Bedrock only substitutes variables
     * for callers that invoke a prompt by ARN. This agent retrieves the text and makes its own
     * Converse call, so the substitution happens here. The name is a contract shared with
     * {@code SupervisorSystemPrompt} in the CDK app, which declares {@code customer} as the
     * template's one input variable.
     */
    static final String CUSTOMER_PLACEHOLDER = "{{customer}}";

    private static final Logger logger = LoggerFactory.getLogger(BedrockSystemPromptTemplate.class);

    private final String template;

    /**
     * @param client Bedrock Agent client, carrying the agent's execution role credentials; that
     * role needs {@code bedrock:GetPrompt} on the prompt, granted by the
     * {@code PromptManagementAccess} policy in {@code CustomerSupportAssistantStack}
     * @param properties which prompt to read, and at which version
     * @throws IllegalStateException when the prompt holds no text variant, or one that does not
     * name the customer
     */
    public BedrockSystemPromptTemplate(BedrockAgentClient client, SystemPromptProperties properties) {
        this.template = retrieve(client, properties);
        logger.info("System prompt {} version {} retrieved from Bedrock Prompt Management ({} characters)",
                properties.id(), properties.version(), template.length());
    }

    @Override
    public String render(String customer) {
        return template.replace(CUSTOMER_PLACEHOLDER, customer);
    }

    private static String retrieve(BedrockAgentClient client, SystemPromptProperties properties) {
        GetPromptResponse prompt = client.getPrompt(GetPromptRequest.builder()
                .promptIdentifier(properties.id())
                .promptVersion(properties.version())
                .build());

        String text = textOf(defaultVariant(prompt, properties));
        if (!text.contains(CUSTOMER_PLACEHOLDER)) {
            // Without the placeholder the model is never told who it is helping, and the
            // sub-agent tools - which take no customer argument - stop being usable. That is a
            // quiet failure the customer sees as the agent asking for an order number, so it is
            // worth refusing to start over.
            throw new IllegalStateException("Prompt " + properties.id() + " version " + properties.version()
                    + " does not contain " + CUSTOMER_PLACEHOLDER + ", so the customer would never be named");
        }
        return text;
    }

    /**
     * The variant named as the prompt's default, or the only one when the prompt names no
     * default. A prompt can carry several variants for A/B comparison; which one is live is the
     * prompt's decision, not this agent's.
     */
    private static PromptVariant defaultVariant(GetPromptResponse prompt, SystemPromptProperties properties) {
        List<PromptVariant> variants = prompt.variants();
        if (variants.isEmpty()) {
            throw new IllegalStateException(
                    "Prompt " + properties.id() + " version " + properties.version() + " has no variants");
        }
        return variants.stream()
                .filter(variant -> variant.name().equals(prompt.defaultVariant()))
                .findFirst()
                .orElseGet(() -> variants.getFirst());
    }

    /** @throws IllegalStateException when the variant is a chat variant rather than a text one */
    private static String textOf(PromptVariant variant) {
        var configuration = variant.templateConfiguration();
        if (configuration == null || configuration.text() == null || configuration.text().text() == null) {
            throw new IllegalStateException("Prompt variant " + variant.name()
                    + " carries no text template; this agent renders the prompt itself and can only read TEXT variants");
        }
        return configuration.text().text();
    }
}
