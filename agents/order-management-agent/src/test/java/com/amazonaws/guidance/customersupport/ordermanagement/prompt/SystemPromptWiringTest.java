package com.amazonaws.guidance.customersupport.ordermanagement.prompt;

import com.amazonaws.guidance.customersupport.ordermanagement.testsupport.FakeBedrockAgentClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers what only shows up once the context is built: that an agent with nowhere to read its
 * instructions from refuses to start, rather than answering customers with none.
 *
 * <p>
 * The happy path is asserted against the configuration directly. Standing the whole context up
 * for it would mean either reaching Bedrock or overriding the client bean the configuration
 * itself defines, and neither is worth the indirection when the bean method is this small.
 */
class SystemPromptWiringTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SystemPromptConfiguration.class);

    @Test
    void readsThePromptWhenAPromptIdIsSet() {
        var client = new FakeBedrockAgentClient().holdingText("You are helping {{customer}}.");
        var properties = new SystemPromptProperties("PROMPT1234", "7", "eu-west-1");

        var template = new SystemPromptConfiguration().systemPromptTemplate(client, properties);

        assertThat(template.render("Ada")).isEqualTo("You are helping Ada.");
    }

    /**
     * The wording is no longer in this codebase, so unlike the guardrail there is nothing to
     * stand down to. The failure has to name the environment variable that is missing, because
     * an agent that started anyway would run with no instructions at all.
     */
    @Test
    void refusesToStartWhenNoPromptIdIsSet() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context).getFailure()
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("BEDROCK_PROMPT_ID");
        });
    }

    /**
     * The environment variable is declared in {@code application.yaml} and resolves to an empty
     * string when unset, which is present as far as a property check is concerned. The check
     * tests for blankness rather than presence, and this is what proves it.
     */
    @Test
    void treatsAnEmptyPromptIdAsNoPrompt() {
        runner.withPropertyValues("system-prompt.id=").run(context -> assertThat(context).hasFailed());
    }

    /** The version the stack publishes is pinned; a locally run agent falls back to DRAFT. */
    @Test
    void defaultsToTheDraftVersion() {
        assertThat(new SystemPromptProperties("PROMPT1234", null, null).version()).isEqualTo("DRAFT");
        assertThat(new SystemPromptProperties("PROMPT1234", "7", null).version()).isEqualTo("7");
    }
}
