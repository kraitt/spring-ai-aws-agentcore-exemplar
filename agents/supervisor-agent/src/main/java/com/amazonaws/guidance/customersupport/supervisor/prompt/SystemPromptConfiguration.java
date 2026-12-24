package com.amazonaws.guidance.customersupport.supervisor.prompt;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;

/**
 * Wires the system prompt the agent runs on to the one Bedrock Prompt Management holds.
 *
 * <p>
 * Unlike the guardrail, which stands down when it is not configured, there is nothing to fall
 * back to here: the wording is no longer in this codebase. A runtime started without a prompt id
 * fails to start, saying which environment variable is missing, rather than answering customers
 * with no instructions at all.
 */
@Configuration
@EnableConfigurationProperties(SystemPromptProperties.class)
public class SystemPromptConfiguration {

    /**
     * Bedrock Agent client used for {@code GetPrompt} only, and only at startup. It carries the
     * agent's execution role credentials, so that role needs {@code bedrock:GetPrompt} on the
     * prompt - granted by the {@code PromptManagementAccess} policy in
     * {@code CustomerSupportAssistantStack}.
     */
    @Bean(destroyMethod = "close")
    BedrockAgentClient promptBedrockAgentClient(SystemPromptProperties properties) {
        return BedrockAgentClient.builder().region(Region.of(properties.region())).build();
    }

    @Bean
    SystemPromptTemplate systemPromptTemplate(BedrockAgentClient promptBedrockAgentClient,
            SystemPromptProperties properties) {
        if (!properties.isConfigured()) {
            throw new IllegalStateException("No system prompt configured: set BEDROCK_PROMPT_ID to the id of the"
                    + " Bedrock Prompt Management prompt holding this agent's instructions. The CDK stack that owns"
                    + " this agent sets it on the runtime.");
        }
        return new BedrockSystemPromptTemplate(promptBedrockAgentClient, properties);
    }
}
