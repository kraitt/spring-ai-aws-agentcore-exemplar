package com.amazonaws.guidance.customersupport.productrecommendation.agent;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers which model the agent talks to. The model id comes from the {@code BEDROCK_MODEL_ID}
 * environment variable the stack sets, substituted in {@code application.yaml} rather than in
 * Java, so this is the only place that seam is checked.
 */
class ModelSelectionWiringTest {

    private static final String MODEL_PROPERTY = "spring.ai.bedrock.converse.chat.options.model";

    /** Loads {@code application.yaml} the way a started agent would. */
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    void invokesTheModelTheEnvironmentNames() {
        runner.withPropertyValues("BEDROCK_MODEL_ID=example.override-model").run(context ->
                assertThat(context.getEnvironment().getProperty(MODEL_PROPERTY))
                        .isEqualTo("example.override-model"));
    }

    /** What a container run outside the stack gets. */
    @Test
    void fallsBackToNovaProWhenNoModelIsConfigured() {
        runner.run(context ->
                assertThat(context.getEnvironment().getProperty(MODEL_PROPERTY))
                        .isEqualTo("eu.amazon.nova-pro-v1:0"));
    }
}
