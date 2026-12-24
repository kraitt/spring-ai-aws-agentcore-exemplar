package com.amazonaws.guidance.customersupport.supervisor.agent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import tools.jackson.databind.ObjectMapper;

import com.amazonaws.guidance.customersupport.supervisor.tools.Screenshot;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Drives the frame mapper as the pure function it is: a stream of text deltas in, a stream of
 * JSON frame payloads out. Assertions are on the exact payload text, which is safe because the
 * frames are built from insertion-ordered {@code ObjectNode}s rather than {@code Map.of}.
 */
class ConverseEventStreamTest {

    private ConverseEventStream eventStream;

    @BeforeEach
    void setUp() {
        eventStream = new ConverseEventStream(new ObjectMapper());
    }

    /** @return every frame the mapper produced for the given deltas, with nothing captured */
    private List<String> encode(Flux<String> deltas) {
        return encode(deltas, List::of);
    }

    /** @return every frame the mapper produced, including any captured images */
    private List<String> encode(Flux<String> deltas, Supplier<List<Screenshot>> screenshots) {
        return eventStream.encode(deltas, screenshots).collectList().block();
    }

    private static final Screenshot SHOT =
            new Screenshot("https://example.com", 1456, 819, "data:image/png;base64,iVBORw==");

    private static final String SHOT_FRAME = "{\"event\":{\"screenshot\":{\"url\":\"https://example.com\","
            + "\"width\":1456,\"height\":819,\"dataUrl\":\"data:image/png;base64,iVBORw==\"}}}";

    /**
     * After the text block closes, before the message stops. Closing the block first flushes
     * the answer the consumer has been accumulating, so the image is attached to a turn whose
     * text is already complete; leaving {@code messageStop} last keeps it as the single frame
     * that means the turn is done.
     */
    @Test
    void sendsACapturedImageBetweenTheTextEndingAndTheMessageStopping() {
        assertThat(encode(Flux.just("here it is"), () -> List.of(SHOT))).containsExactly(
                "{\"event\":{\"messageStart\":{\"role\":\"assistant\"}}}",
                "{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,\"delta\":{\"text\":\"here it is\"}}}}",
                "{\"event\":{\"contentBlockStop\":{\"contentBlockIndex\":0}}}",
                SHOT_FRAME,
                "{\"event\":{\"messageStop\":{\"stopReason\":\"end_turn\"}}}");
    }

    @Test
    void sendsOneFramePerCapturedImage() {
        var second = new Screenshot("https://example.org", 800, 600, "data:image/png;base64,b");

        assertThat(encode(Flux.just("two"), () -> List.of(SHOT, second)))
                .filteredOn(frame -> frame.contains("screenshot"))
                .hasSize(2)
                .last(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("https://example.org");
    }

    @Test
    void addsNothingToATurnThatCapturedNoImage() {
        assertThat(encode(Flux.just("hello"))).noneMatch(frame -> frame.contains("screenshot"));
    }

    /**
     * The images are drained, not read: asking for them before the model has finished would
     * take them before the tool had put them there, and leave them stranded for the next turn.
     */
    @Test
    void doesNotAskForTheImagesUntilTheTextHasFinished() {
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        var deltas = Flux.just("a", "b").doOnComplete(() -> assertThat(asked).hasValue(0));

        encode(deltas, () -> {
            asked.incrementAndGet();
            return List.of();
        });

        assertThat(asked).hasValue(1);
    }

    /**
     * A turn that failed after the capture still captured. The customer gets the partial
     * answer, the picture that was already taken, and the error -- rather than the picture
     * being stranded in the relay until it expired.
     */
    @Test
    void sendsACapturedImageEvenWhenTheTurnFailedAfterTakingIt() {
        var frames = encode(Flux.concat(Flux.just("partial"), Flux.error(new IllegalStateException("boom"))),
                () -> List.of(SHOT));

        assertThat(frames).contains(SHOT_FRAME);
        assertThat(frames.getLast()).contains("\"error\":\"boom\"");
        assertThat(frames).noneMatch(frame -> frame.contains("messageStop"));
    }

    /** A failure while draining must not replace an answer that arrived perfectly well. */
    @Test
    void stillClosesTheTurnWhenTheImagesCannotBeCollected() {
        var frames = encode(Flux.just("hello"), () -> {
            throw new IllegalStateException("relay unavailable");
        });

        assertThat(frames).noneMatch(frame -> frame.contains("screenshot"));
        assertThat(frames.getLast()).contains("messageStop");
    }

    @Test
    void wrapsASingleDeltaInTheFullFrameSequence() {
        assertThat(encode(Flux.just("hello"))).containsExactly(
                "{\"event\":{\"messageStart\":{\"role\":\"assistant\"}}}",
                "{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,\"delta\":{\"text\":\"hello\"}}}}",
                "{\"event\":{\"contentBlockStop\":{\"contentBlockIndex\":0}}}",
                "{\"event\":{\"messageStop\":{\"stopReason\":\"end_turn\"}}}");
    }

    @Test
    void emitsOneDeltaFramePerChunkInOrder() {
        assertThat(encode(Flux.just("a", "b", "c"))).hasSize(6)
                .filteredOn(frame -> frame.contains("contentBlockDelta"))
                .containsExactly(
                        "{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,\"delta\":{\"text\":\"a\"}}}}",
                        "{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,\"delta\":{\"text\":\"b\"}}}}",
                        "{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,\"delta\":{\"text\":\"c\"}}}}");
    }

    /**
     * The point of the whole change: frames go out as the model produces them, not once it has
     * finished. Every other test here collects the completed stream and would pass just as well
     * against an encoder that buffered the answer and replayed it, so this is the one that pins
     * incremental delivery.
     *
     * <p>
     * Virtual time separates the two deltas by a second. {@code messageStart} and the frame for
     * the first delta are asserted to arrive while the second delta's second has not yet
     * elapsed — which an encoder that waited for the source to complete could not do.
     */
    @Test
    void emitsEachFrameBeforeTheSourceHasFinished() {
        StepVerifier.withVirtualTime(() -> eventStream.encode(
                        Flux.just("first", "second").delayElements(Duration.ofSeconds(1)), List::of))
                .expectSubscription()
                // Before the source has emitted anything at all.
                .expectNext("{\"event\":{\"messageStart\":{\"role\":\"assistant\"}}}")
                .expectNoEvent(Duration.ofSeconds(1))
                // While the second delta is still a second away.
                .expectNext("{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,"
                        + "\"delta\":{\"text\":\"first\"}}}}")
                .expectNoEvent(Duration.ofSeconds(1))
                .expectNext("{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,"
                        + "\"delta\":{\"text\":\"second\"}}}}")
                .expectNext("{\"event\":{\"contentBlockStop\":{\"contentBlockIndex\":0}}}")
                .expectNext("{\"event\":{\"messageStop\":{\"stopReason\":\"end_turn\"}}}")
                // Wall-clock bound, not virtual: an encoder that buffered would emit nothing
                // until the source completed, and virtual time only advances as the verifier
                // reaches each step -- so without this the test would hang rather than fail.
                .expectComplete()
                .verify(Duration.ofSeconds(10));
    }

    /**
     * All text sits in content block zero: {@code .stream().content()} yields a flat stream of
     * assistant text, so there is never a second block to number.
     */
    @Test
    void putsEveryDeltaInContentBlockZero() {
        assertThat(encode(Flux.just("a", "b"))).allSatisfy(
                frame -> assertThat(frame).doesNotContain("\"contentBlockIndex\":1"));
    }

    @Test
    void escapesTextThatWouldOtherwiseBreakTheFrame() {
        assertThat(encode(Flux.just("say \"hi\"\nthen stop"))).contains(
                "{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,"
                        + "\"delta\":{\"text\":\"say \\\"hi\\\"\\nthen stop\"}}}}");
    }

    /** An empty delta carries no text, so it would render as a frame saying nothing. */
    @Test
    void dropsEmptyDeltas() {
        assertThat(encode(Flux.just("a", "", "b"))).hasSize(5);
    }

    /** A model that produced nothing still gets a well-formed, complete envelope. */
    @Test
    void stillFramesAStreamThatCarriedNoText() {
        assertThat(encode(Flux.empty())).containsExactly(
                "{\"event\":{\"messageStart\":{\"role\":\"assistant\"}}}",
                "{\"event\":{\"contentBlockStop\":{\"contentBlockIndex\":0}}}",
                "{\"event\":{\"messageStop\":{\"stopReason\":\"end_turn\"}}}");
    }

    /**
     * Both keys are required: {@code ResponseValidity.streamedContent} in the test client
     * reports a streamed error only when it finds {@code error} and {@code error_type}
     * together, and misreports the body as carrying no answer when it finds just one.
     */
    @Test
    void reportsAMidStreamFailureAsAnErrorFrame() {
        var frames = encode(Flux.concat(Flux.just("partial"),
                Flux.error(new IllegalStateException("the sub-agent timed out"))));

        assertThat(frames).last()
                .isEqualTo("{\"error\":\"the sub-agent timed out\",\"error_type\":\"IllegalStateException\"}");
    }

    /** Whatever was already said stands; the error frame is appended, not substituted. */
    @Test
    void keepsTheDeltasEmittedBeforeAFailure() {
        var frames = encode(Flux.concat(Flux.just("partial"),
                Flux.error(new IllegalStateException("boom"))));

        assertThat(frames).element(1)
                .isEqualTo("{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,"
                        + "\"delta\":{\"text\":\"partial\"}}}}");
    }

    /**
     * The block is closed but the message is not. {@code SseState} in the test client flushes a
     * block's accumulated text only on {@code contentBlockStop}, so without that frame the
     * partial answer would be silently dropped; the absent {@code messageStop} is what still
     * marks the answer incomplete.
     */
    @Test
    void closesTheBlockButNotTheMessageAfterAFailure() {
        var frames = encode(Flux.concat(Flux.just("partial"),
                Flux.error(new IllegalStateException("boom"))));

        assertThat(frames).anyMatch(frame -> frame.contains("contentBlockStop"))
                .noneMatch(frame -> frame.contains("messageStop"));
        assertThat(frames).element(2)
                .isEqualTo("{\"event\":{\"contentBlockStop\":{\"contentBlockIndex\":0}}}");
        assertThat(frames).last()
                .isEqualTo("{\"error\":\"boom\",\"error_type\":\"IllegalStateException\"}");
    }

    /** An exception with no message must still produce a parseable frame. */
    @Test
    void describesAFailureThatCarriedNoMessage() {
        var frames = encode(Flux.error(new IllegalStateException()));

        assertThat(frames).last()
                .isEqualTo("{\"error\":\"IllegalStateException\",\"error_type\":\"IllegalStateException\"}");
    }
}
