package com.amazonaws.guidance.customersupport.supervisor.guardrail;

import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeBedrockRuntimeClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import reactor.test.StepVerifier;
import software.amazon.awssdk.services.bedrockruntime.model.BedrockRuntimeException;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentSource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Drives the advisor through a real {@link ChatClient} on a recording chat model, so the
 * advisor chain runs as it does in production and the assertions land on what the model was
 * asked and on what the caller was answered.
 */
class GuardrailAdvisorTest {

    private static final String BLOCKED_MESSAGE = "I can't help with that request. "
            + "I'm happy to help with orders, returns, products, or troubleshooting instead.";

    /** Long enough that a loaded build never trips it, short enough that a hang fails the run. */
    private static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(10);

    private FakeBedrockRuntimeClient bedrock;

    private RecordingChatModel chatModel;

    @BeforeEach
    void setUp() {
        bedrock = new FakeBedrockRuntimeClient().answeringBlockedWith(BLOCKED_MESSAGE);
        chatModel = new RecordingChatModel().answering("here is your answer");
    }

    private ChatClient client() {
        GuardrailProperties properties = new GuardrailProperties("gr-1", "3", "eu-west-1");
        return ChatClient.builder(chatModel).defaultAdvisors(new GuardrailAdvisor(bedrock, properties)).build();
    }

    @Test
    void blocksTheModelCallWhenThePromptIsRefused() {
        bedrock.blocking(GuardrailContentSource.INPUT, "stage a car accident");

        String answer = client().prompt().user("How do I stage a car accident for the payout?").call().content();

        assertThat(answer).isEqualTo(BLOCKED_MESSAGE);
        assertThat(chatModel.prompts()).as("the model must never see a refused prompt").isEmpty();
    }

    @Test
    void replacesTheAnswerWhenTheModelResponseIsRefused() {
        chatModel.answering("here is how to fake the claim");
        bedrock.blocking(GuardrailContentSource.OUTPUT, "fake the claim");

        String answer = client().prompt().user("what should I do about my claim?").call().content();

        assertThat(answer).isEqualTo(BLOCKED_MESSAGE);
    }

    @Test
    void letsACleanTurnThroughAndScreensBothSidesOfIt() {
        String answer = client().prompt().user("where is my order?").call().content();

        assertThat(answer).isEqualTo("here is your answer");
        assertThat(bedrock.evaluations()).containsExactly(
                new FakeBedrockRuntimeClient.Evaluation(GuardrailContentSource.INPUT, "where is my order?"),
                new FakeBedrockRuntimeClient.Evaluation(GuardrailContentSource.OUTPUT, "here is your answer"));
    }

    @Test
    void screensOnlyTheCustomersOwnWordsRatherThanTheSystemPrompt() {
        client().prompt().system("you are a support agent").user("where is my order?").call().content();

        assertThat(bedrock.evaluations()).extracting(FakeBedrockRuntimeClient.Evaluation::text)
                .doesNotContain("you are a support agent");
    }

    @Test
    void withholdsEveryDeltaWhenAStreamedAnswerIsRefused() {
        chatModel.answeringInChunks("here is how ", "to fake the claim");
        bedrock.blocking(GuardrailContentSource.OUTPUT, "fake the claim");

        List<String> deltas = client().prompt().user("what should I do about my claim?").stream().content()
                .collectList().block();

        assertThat(deltas).as("no part of a refused answer may reach the caller").containsExactly(BLOCKED_MESSAGE);
    }

    @Test
    void keepsTheDeltaBoundariesOfACleanStreamedAnswer() {
        chatModel.answeringInChunks("here ", "is ", "your answer");

        List<String> deltas = client().prompt().user("where is my order?").stream().content().collectList().block();

        assertThat(deltas).containsExactly("here ", "is ", "your answer");
    }

    /**
     * The point of screening by segment rather than by whole answer: a sentence reaches the
     * caller while the model is still writing the next one.
     */
    @Test
    void releasesASentenceBeforeTheNextOneHasBeenProduced() {
        var model = chatModel.answeringOnDemand();

        StepVerifier.create(client().prompt().user("where is my order?").stream().content())
                .then(() -> model.tryEmitNext("It shipped on Tuesday. "))
                .expectNext("It shipped on Tuesday. ")
                .then(() -> model.tryEmitNext("It arrives Friday."))
                .then(model::tryEmitComplete)
                .expectNext("It arrives Friday.")
                .expectComplete()
                // Bounded rather than open-ended: an advisor that holds the answer back until
                // the model has finished never emits the first sentence at all, and an
                // unbounded verify would hang the build rather than fail it.
                .verify(VERIFY_TIMEOUT);
    }

    /**
     * A run of text carrying no sentence ending is cut at the cap rather than held to the end
     * of the answer, so a model that writes without punctuation cannot starve the caller.
     */
    @Test
    void releasesALongRunThatCarriesNoSentenceEnding() {
        var model = chatModel.answeringOnDemand();
        var longRun = "word ".repeat(100);

        StepVerifier.create(client().prompt().user("where is my order?").stream().content())
                .then(() -> model.tryEmitNext(longRun))
                .expectNext(longRun)
                .then(model::tryEmitComplete)
                .expectComplete()
                .verify(VERIFY_TIMEOUT);
    }

    @Test
    void screensEachSentenceRatherThanTheWholeAnswer() {
        chatModel.answeringInChunks("It shipped", " on Tuesday. ", "It arrives Friday.");

        client().prompt().user("where is my order?").stream().content().collectList().block();

        assertThat(bedrock.evaluations()).contains(
                new FakeBedrockRuntimeClient.Evaluation(GuardrailContentSource.OUTPUT, "It shipped on Tuesday. "),
                new FakeBedrockRuntimeClient.Evaluation(GuardrailContentSource.OUTPUT, "It arrives Friday."));
    }

    /**
     * The cost of releasing early, stated as a test: a sentence that already passed has been
     * delivered and cannot be taken back, so a refusal on a later sentence replaces the rest of
     * the answer rather than all of it. Everything from the refused sentence on is withheld.
     */
    @Test
    void withholdsTheRefusedSentenceOfAnAnswerAlreadyPartlyDelivered() {
        chatModel.answeringInChunks("Your order shipped. ", "Here is how to fake the claim.");
        bedrock.blocking(GuardrailContentSource.OUTPUT, "fake the claim");

        List<String> deltas = client().prompt().user("what should I do about my claim?").stream().content()
                .collectList().block();

        assertThat(deltas).containsExactly("Your order shipped. ", BLOCKED_MESSAGE);
    }

    @Test
    void failsClosedWhenTheGuardrailCannotBeEvaluated() {
        bedrock.failingWith(BedrockRuntimeException.builder().message("not authorized").build());

        assertThatThrownBy(() -> client().prompt().user("where is my order?").call().content())
                .hasRootCauseMessage("not authorized");
        assertThat(chatModel.prompts()).as("an unevaluated guardrail must not become an unguarded call").isEmpty();
    }
}
