package com.amazonaws.guidance.customersupport.productrecommendation.prompt;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which Bedrock Prompt Management prompt holds this agent's system prompt, and where it lives.
 *
 * @param id the prompt id, set on the runtime as {@code BEDROCK_PROMPT_ID} by the CDK stack
 * that owns this agent; blank when the agent runs outside that stack
 * @param version the prompt version to read. Defaults to {@code DRAFT} so a locally run agent
 * picks up the latest saved wording; deployed runtimes are given the numeric version the stack
 * published, so a prompt edited in the console does not change what a deployed agent says until
 * the stack redeploys.
 * @param region the region holding the prompt
 */
@ConfigurationProperties(prefix = "system-prompt")
public record SystemPromptProperties(String id, String version, String region) {

    private static final String DEFAULT_VERSION = "DRAFT";

    private static final String DEFAULT_REGION = "eu-west-1";

    public SystemPromptProperties {
        version = (version != null && !version.isBlank()) ? version : DEFAULT_VERSION;
        region = (region != null && !region.isBlank()) ? region : DEFAULT_REGION;
    }

    /**
     * @return whether a prompt id was supplied. Unlike the guardrail, an agent with no prompt
     * cannot carry on without one, so {@code SystemPromptConfiguration} refuses to start rather
     * than standing down.
     */
    public boolean isConfigured() {
        return id != null && !id.isBlank();
    }
}
