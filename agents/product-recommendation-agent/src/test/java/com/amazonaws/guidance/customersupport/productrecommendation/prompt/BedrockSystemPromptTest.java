package com.amazonaws.guidance.customersupport.productrecommendation.prompt;

import com.amazonaws.guidance.customersupport.productrecommendation.testsupport.FakeBedrockAgentClient;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptRequest;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptResponse;
import software.amazon.awssdk.services.bedrockagent.model.PromptVariant;
import software.amazon.awssdk.services.bedrockagent.model.ResourceNotFoundException;

import static com.amazonaws.guidance.customersupport.productrecommendation.testsupport.FakeBedrockAgentClient.textVariant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Covers reading the system prompt out of Bedrock Prompt Management: which prompt is asked for,
 * which variant is used, and the shapes that have to be refused
 * rather than rendered into instructions the model cannot act on.
 */
class BedrockSystemPromptTest {

    private static final SystemPromptProperties PROPERTIES =
            new SystemPromptProperties("PROMPT1234", "7", "eu-west-1");

    private static BedrockSystemPrompt prompt(FakeBedrockAgentClient client) {
        return new BedrockSystemPrompt(client, PROPERTIES);
    }

    // --- reading it -------------------------------------------------------------------------

    @Test
    void readsTheConfiguredPromptAtThePinnedVersion() {
        var client = new FakeBedrockAgentClient().holdingText("helping");

        prompt(client);

        assertThat(client.requests()).singleElement()
                .extracting(GetPromptRequest::promptIdentifier, GetPromptRequest::promptVersion)
                .containsExactly("PROMPT1234", "7");
    }

    /**
     * The read happens once, when the bean is built: the pinned version is an immutable
     * snapshot, so a control-plane call per customer turn would buy nothing.
     */
    @Test
    void readsThePromptOnceHoweverOftenItIsUsed() {
        var client = new FakeBedrockAgentClient().holdingText("helping");
        var prompt = prompt(client);

        prompt.text();
        prompt.text();

        assertThat(client.requests()).hasSize(1);
    }

    /** A prompt can carry several variants; which one is live is the prompt's decision. */
    @Test
    void usesTheVariantThePromptNamesAsItsDefault() {
        var client = new FakeBedrockAgentClient().holding(GetPromptResponse.builder()
                .defaultVariant("live")
                .variants(textVariant("experiment", "experimental"),
                        textVariant("live", "live"))
                .build());

        assertThat(prompt(client).text()).isEqualTo("live");
    }

    /** A prompt with one variant and no declared default still has an obvious answer. */
    @Test
    void fallsBackToTheOnlyVariantWhenThePromptNamesNoDefault() {
        var client = new FakeBedrockAgentClient()
                .holding(GetPromptResponse.builder().variants(textVariant("product-recommendation", "only")).build());

        assertThat(prompt(client).text()).isEqualTo("only");
    }

    @Test
    void leavesTheTextExactlyAsItWasDeployed() {
        var client = new FakeBedrockAgentClient().holdingText("line one\n\n- 100% unchanged\n");

        assertThat(prompt(client).text()).isEqualTo("line one\n\n- 100% unchanged\n");
    }

    // --- shapes it refuses --------------------------------------------------------------------

    /** This agent fills no variables in, so the model would be shown the literal braces. */
    @Test
    void refusesAPromptThatExpectsAVariable() {
        var client = new FakeBedrockAgentClient().holdingText("You are helping {{customer}}.");

        assertThatThrownBy(() -> prompt(client)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("{{variable}}")
                .hasMessageContaining("PROMPT1234");
    }

    @Test
    void refusesAPromptWithNoVariants() {
        var client = new FakeBedrockAgentClient().holding(GetPromptResponse.builder().build());

        assertThatThrownBy(() -> prompt(client)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no variants");
    }

    /** Only TEXT variants can be rendered here; the agent makes its own Converse call. */
    @Test
    void refusesAVariantThatCarriesNoTextTemplate() {
        var client = new FakeBedrockAgentClient().holding(GetPromptResponse.builder()
                .defaultVariant("chat")
                .variants(PromptVariant.builder().name("chat").templateType("CHAT").build())
                .build());

        assertThatThrownBy(() -> prompt(client)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("carries no text template");
    }

    /**
     * A missing prompt or a missing {@code bedrock:GetPrompt} permission surfaces while the
     * context is being built, which fails the agent's startup rather than every invocation.
     */
    @Test
    void letsAFailedReadFailTheAgentsStartup() {
        var client = new FakeBedrockAgentClient()
                .failingWith(ResourceNotFoundException.builder().message("prompt not found").build());

        assertThatThrownBy(() -> prompt(client)).isInstanceOf(ResourceNotFoundException.class);
    }
}
