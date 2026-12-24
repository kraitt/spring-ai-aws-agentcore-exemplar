package com.amazonaws.guidance.customersupport.productrecommendation.guardrail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;

/**
 * Registers the guardrail advisor on every {@code ChatClient} the agent builds.
 *
 * <p>
 * Wired through a {@link ChatClientCustomizer} rather than at each call site: Spring AI's
 * autoconfiguration applies customizers to the {@code ChatClient.Builder} it hands out, so
 * the guardrail covers whatever the agent asks the model without any of the agent code
 * having to remember it.
 *
 * <p>
 * The beans exist only when a guardrail id was supplied, so the agent still starts outside
 * the CDK stack - unguarded, and saying so.
 */
@Configuration
@EnableConfigurationProperties(GuardrailProperties.class)
public class GuardrailConfiguration {

    private static final Logger logger = LoggerFactory.getLogger(GuardrailConfiguration.class);

    /**
     * Bedrock client used for {@code ApplyGuardrail} only. It carries the agent's execution
     * role credentials, so that role needs {@code bedrock:ApplyGuardrail} on the guardrail -
     * granted by the {@code GuardrailAccess} policy in {@code CustomerSupportAssistantStack}.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnExpression("!'${guardrail.id:}'.isBlank()")
    BedrockRuntimeClient guardrailBedrockRuntimeClient(GuardrailProperties properties) {
        return BedrockRuntimeClient.builder().region(Region.of(properties.region())).build();
    }

    @Bean
    @ConditionalOnExpression("!'${guardrail.id:}'.isBlank()")
    GuardrailAdvisor guardrailAdvisor(BedrockRuntimeClient guardrailBedrockRuntimeClient,
            GuardrailProperties properties) {
        logger.info("Guardrail {} version {} applies to every model call", properties.id(), properties.version());
        return new GuardrailAdvisor(guardrailBedrockRuntimeClient, properties);
    }

    @Bean
    @ConditionalOnExpression("!'${guardrail.id:}'.isBlank()")
    ChatClientCustomizer guardrailChatClientCustomizer(GuardrailAdvisor guardrailAdvisor) {
        return builder -> builder.defaultAdvisors(guardrailAdvisor);
    }

    /**
     * Announces the gap when no guardrail is configured. Registered as a customizer that
     * changes nothing so the warning is tied to the builder it failed to guard.
     */
    @Bean
    @ConditionalOnExpression("'${guardrail.id:}'.isBlank()")
    ChatClientCustomizer unguardedChatClientWarning() {
        return builder -> logger.warn("No guardrail id configured; model calls run unguarded");
    }
}
