package com.amazonaws.guidance.customersupport.productrecommendation.guardrail;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which Bedrock guardrail to evaluate, and where it lives.
 *
 * @param id the guardrail id, set on the runtime as {@code BEDROCK_GUARDRAIL_ID} by the CDK
 * stack that owns this agent; blank when the agent runs outside that stack
 * @param version the guardrail version to pin. Defaults to {@code DRAFT} so a locally run
 * agent still evaluates the latest saved configuration; deployed runtimes are given the
 * numeric version the stack published.
 * @param region the region holding the guardrail, which is also the region the model is
 * invoked in
 */
@ConfigurationProperties(prefix = "guardrail")
public record GuardrailProperties(String id, String version, String region) {

    private static final String DEFAULT_VERSION = "DRAFT";

    private static final String DEFAULT_REGION = "eu-west-1";

    public GuardrailProperties {
        version = (version != null && !version.isBlank()) ? version : DEFAULT_VERSION;
        region = (region != null && !region.isBlank()) ? region : DEFAULT_REGION;
    }

    /**
     * @return whether a guardrail id was supplied. When it was not, no advisor is registered
     * and model calls are unguarded, which is why {@code GuardrailConfiguration} says so
     * loudly at startup.
     */
    public boolean isConfigured() {
        return id != null && !id.isBlank();
    }
}
