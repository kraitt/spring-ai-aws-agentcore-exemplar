package com.amazonaws.guidance.customersupport.productrecommendation.guardrail;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers what only shows up once the context is built: whether the guardrail beans appear at
 * all. The advisor is registered through autoconfiguration rather than at a call site, so a
 * condition that silently fails to match would leave every model call unguarded without any
 * unit test noticing.
 */
class GuardrailWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(GuardrailConfiguration.class);

    @Test
    void registersTheAdvisorWhenAGuardrailIdIsSet() {
        runner.withPropertyValues("guardrail.id=gr-1", "guardrail.version=3", "guardrail.region=eu-west-1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(GuardrailAdvisor.class);
                    assertThat(context).hasSingleBean(ChatClientCustomizer.class);
                });
    }

    /**
     * A runtime deployed outside the CDK stack has no guardrail id. The agent has to start
     * anyway, so the advisor stands down rather than failing the context.
     */
    @Test
    void standsDownWhenNoGuardrailIdIsSet() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(GuardrailAdvisor.class);
        });
    }

    /**
     * The environment variable is declared in {@code application.yaml} and resolves to an
     * empty string when unset, which is present as far as a property check is concerned. The
     * conditions test for blankness rather than presence, and this is what proves it.
     */
    @Test
    void treatsAnEmptyGuardrailIdAsNoGuardrail() {
        runner.withPropertyValues("guardrail.id=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(GuardrailAdvisor.class);
        });
    }

    /** The version the stack publishes is pinned; a locally run agent falls back to DRAFT. */
    @Test
    void defaultsToTheDraftVersion() {
        assertThat(new GuardrailProperties("gr-1", null, null).version()).isEqualTo("DRAFT");
        assertThat(new GuardrailProperties("gr-1", "3", null).version()).isEqualTo("3");
    }
}
