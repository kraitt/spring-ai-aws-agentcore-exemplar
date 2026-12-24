package com.amazonaws.guidance.customersupport.supervisor.prompt;

import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeBedrockAgentClient;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptRequest;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptResponse;
import software.amazon.awssdk.services.bedrockagent.model.PromptVariant;
import software.amazon.awssdk.services.bedrockagent.model.ResourceNotFoundException;

import static com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeBedrockAgentClient.textVariant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Covers reading the system prompt out of Bedrock Prompt Management: which prompt is asked for,
 * which variant is used, how the customer is named, and the shapes that have to be refused
 * rather than rendered into instructions the model cannot act on.
 */
class BedrockSystemPromptTemplateTest {

    private static final SystemPromptProperties PROPERTIES =
            new SystemPromptProperties("PROMPT1234", "7", "eu-west-1");

    private static BedrockSystemPromptTemplate template(FakeBedrockAgentClient client) {
        return new BedrockSystemPromptTemplate(client, PROPERTIES);
    }

    // --- reading it -------------------------------------------------------------------------

    @Test
    void readsTheConfiguredPromptAtThePinnedVersion() {
        var client = new FakeBedrockAgentClient().holdingText("helping {{customer}}");

        template(client);

        assertThat(client.requests()).singleElement()
                .extracting(GetPromptRequest::promptIdentifier, GetPromptRequest::promptVersion)
                .containsExactly("PROMPT1234", "7");
    }

    /**
     * The read happens once, when the bean is built: the pinned version is an immutable
     * snapshot, so a control-plane call per customer turn would buy nothing.
     */
    @Test
    void readsThePromptOnceHoweverOftenItIsRendered() {
        var client = new FakeBedrockAgentClient().holdingText("helping {{customer}}");
        var template = template(client);

        template.render("Ada Lovelace");
        template.render("Grace Hopper");

        assertThat(client.requests()).hasSize(1);
    }

    /** A prompt can carry several variants; which one is live is the prompt's decision. */
    @Test
    void usesTheVariantThePromptNamesAsItsDefault() {
        var client = new FakeBedrockAgentClient().holding(GetPromptResponse.builder()
                .defaultVariant("live")
                .variants(textVariant("experiment", "experimental {{customer}}"),
                        textVariant("live", "live {{customer}}"))
                .build());

        assertThat(template(client).render("Ada")).isEqualTo("live Ada");
    }

    /** A prompt with one variant and no declared default still has an obvious answer. */
    @Test
    void fallsBackToTheOnlyVariantWhenThePromptNamesNoDefault() {
        var client = new FakeBedrockAgentClient()
                .holding(GetPromptResponse.builder().variants(textVariant("supervisor", "only {{customer}}")).build());

        assertThat(template(client).render("Ada")).isEqualTo("only Ada");
    }

    // --- naming the customer ----------------------------------------------------------------

    @Test
    void namesTheCustomerWhereTheTemplateLeavesRoomForThem() {
        var client = new FakeBedrockAgentClient()
                .holdingText("You are helping {{customer}}.\nNever ask {{customer}} who they are.");

        assertThat(template(client).render("Ada Lovelace (customer ID: CUST-1)"))
                .isEqualTo("You are helping Ada Lovelace (customer ID: CUST-1).\n"
                        + "Never ask Ada Lovelace (customer ID: CUST-1) who they are.");
    }

    @Test
    void leavesTheRestOfTheTemplateExactlyAsItWasDeployed() {
        var client = new FakeBedrockAgentClient().holdingText("line one\n\n- {{customer}}\n- 100% unchanged\n");

        assertThat(template(client).render("Ada")).isEqualTo("line one\n\n- Ada\n- 100% unchanged\n");
    }

    // --- shapes it refuses --------------------------------------------------------------------

    /**
     * Without the placeholder the model is never told who it is helping, and the sub-agent
     * tools stop being usable -- a failure the customer sees as the agent asking for an order
     * number, so it is worth refusing to start over.
     */
    @Test
    void refusesAPromptThatWouldNeverNameTheCustomer() {
        var client = new FakeBedrockAgentClient().holdingText("You are a customer support agent.");

        assertThatThrownBy(() -> template(client)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("{{customer}}")
                .hasMessageContaining("PROMPT1234");
    }

    @Test
    void refusesAPromptWithNoVariants() {
        var client = new FakeBedrockAgentClient().holding(GetPromptResponse.builder().build());

        assertThatThrownBy(() -> template(client)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no variants");
    }

    /** Only TEXT variants can be rendered here; the agent makes its own Converse call. */
    @Test
    void refusesAVariantThatCarriesNoTextTemplate() {
        var client = new FakeBedrockAgentClient().holding(GetPromptResponse.builder()
                .defaultVariant("chat")
                .variants(PromptVariant.builder().name("chat").templateType("CHAT").build())
                .build());

        assertThatThrownBy(() -> template(client)).isInstanceOf(IllegalStateException.class)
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

        assertThatThrownBy(() -> template(client)).isInstanceOf(ResourceNotFoundException.class);
    }
}
