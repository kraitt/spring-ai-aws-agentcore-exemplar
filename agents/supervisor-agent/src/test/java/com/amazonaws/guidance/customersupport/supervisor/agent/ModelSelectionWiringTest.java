package com.amazonaws.guidance.customersupport.supervisor.agent;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers which model the deployed supervisor talks to.
 *
 * <p>
 * The stack passes a model id in {@code BEDROCK_MODEL_ID}, and {@code application.yaml} maps
 * it onto the Spring AI property, so this is the only place the seam between the CDK
 * environment variable and the model the agent invokes is checked.
 */
class ModelSelectionWiringTest {

    private static final String MODEL_PROPERTY = "spring.ai.bedrock.converse.chat.options.model";

    /** Loads {@code application.yaml} the way a started agent would. */
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer());

    /** What a deployed runtime gets. */
    @Test
    void invokesTheModelTheStackPassesIt() {
        String modelId = "example.override-model";

        runner.withPropertyValues("BEDROCK_MODEL_ID=" + modelId).run(context ->
                assertThat(context.getEnvironment().getProperty(MODEL_PROPERTY)).isEqualTo(modelId));
    }

    /** What a container run outside the stack gets: the same model the stack defaults to. */
    @Test
    void fallsBackToNovaProWhenNoModelIsConfigured() {
        runner.run(context ->
                assertThat(context.getEnvironment().getProperty(MODEL_PROPERTY))
                        .isEqualTo("eu.amazon.nova-pro-v1:0"));
    }
}
