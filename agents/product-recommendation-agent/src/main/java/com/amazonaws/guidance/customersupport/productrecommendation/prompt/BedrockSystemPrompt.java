package com.amazonaws.guidance.customersupport.productrecommendation.prompt;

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
public class BedrockSystemPrompt implements SystemPrompt {

    /**
     * How a Prompt Management variable opens. Bedrock only substitutes variables for callers
     * that invoke a prompt by ARN; this agent retrieves the text and has nothing to fill one
     * in with, so {@code ProductRecommendationSystemPrompt} in the CDK app declares none.
     */
    private static final String VARIABLE_OPENING = "{{";

    private static final Logger logger = LoggerFactory.getLogger(BedrockSystemPrompt.class);

    private final String text;

    /**
     * @param client Bedrock Agent client, carrying the agent's execution role credentials; that
     * role needs {@code bedrock:GetPrompt} on the prompt, granted by {@code ProductRecommendationAgentStack}
     * through {@code AgentSystemPrompt.grantRead}
     * @param properties which prompt to read, and at which version
     * @throws IllegalStateException when the prompt holds no text variant, or one that expects
     * a variable to be filled in
     */
    public BedrockSystemPrompt(BedrockAgentClient client, SystemPromptProperties properties) {
        this.text = retrieve(client, properties);
        logger.info("System prompt {} version {} retrieved from Bedrock Prompt Management ({} characters)",
                properties.id(), properties.version(), text.length());
    }

    @Override
    public String text() {
        return text;
    }

    private static String retrieve(BedrockAgentClient client, SystemPromptProperties properties) {
        GetPromptResponse prompt = client.getPrompt(GetPromptRequest.builder()
                .promptIdentifier(properties.id())
                .promptVersion(properties.version())
                .build());

        String text = textOf(defaultVariant(prompt, properties));
        if (text.contains(VARIABLE_OPENING)) {
            // Nothing here would substitute it, so the model would be shown the literal braces.
            throw new IllegalStateException("Prompt " + properties.id() + " version " + properties.version()
                    + " contains a " + VARIABLE_OPENING + "variable}}, and this agent fills none in");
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
