package com.amazonaws.guidance.customersupport.supervisor.agent;

import com.amazonaws.guidance.customersupport.supervisor.tools.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.function.Supplier;

/**
 * Maps a stream of assistant text deltas onto the Bedrock Converse event frames the client
 * already knows how to read.
 *
 * <p>
 * Payloads only: Spring writes the {@code data:} prefix and the blank line that separates
 * frames, so nothing here deals in server-sent event syntax.
 *
 * <p>
 * Frames are built from {@link ObjectNode}, which preserves insertion order, rather than from
 * {@code Map.of}, whose iteration order is randomised per JVM run. The wire output is therefore
 * byte-for-byte stable, which is what lets the tests assert on it directly.
 */
@Component
public class ConverseEventStream {

    private static final Logger logger = LoggerFactory.getLogger(ConverseEventStream.class);

    /**
     * Every delta belongs to the same content block. {@code ChatClient.stream().content()}
     * flattens the model's output to plain text, so there is never a second block to number.
     */
    private static final int CONTENT_BLOCK_INDEX = 0;

    private final ObjectMapper objectMapper;

    public ConverseEventStream(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @param deltas the assistant text as the model produces it
     * @return the frame payloads to send, opening with {@code messageStart} and closing with
     * {@code contentBlockStop} then {@code messageStop} -- or, when the deltas fail part way,
     * closing with {@code contentBlockStop} then an error frame, with no {@code messageStop}
     * <p>
     * {@code contentBlockStop} is emitted on the failure path too, because that is the frame the
     * consumer flushes accumulated block text on: without it every delta already sent is
     * discarded and the partial answer is lost. Omitting only {@code messageStop} is what marks
     * the answer incomplete.
     */
    public Flux<String> encode(Flux<String> deltas, Supplier<List<Screenshot>> screenshots) {
        return Flux.concat(Flux.just(messageStart()),
                        // Empty deltas are dropped rather than framed: a delta frame carrying no
                        // text says nothing, and the model emits them at block boundaries.
                        deltas.filter(delta -> !delta.isEmpty()).map(this::contentBlockDelta),
                        Flux.just(contentBlockStop()),
                        screenshotFrames(screenshots),
                        Flux.just(messageStop()))
                // Reached only when the deltas failed. concat abandons the tail it had not yet
                // subscribed to, so the block is closed here instead -- flushing whatever text
                // was already sent -- and messageStop is the one frame left unsent. Anything
                // already captured is still sent: the turn failing does not un-take a picture,
                // and leaving it behind would strand it until the relay expired it.
                .onErrorResume(failure -> Flux.concat(Flux.just(contentBlockStop()),
                        screenshotFrames(screenshots), Flux.just(error(failure))));
    }

    /**
     * @param screenshots the images captured during the turn, asked for only once the text
     * before them has finished
     * @return one frame per image, or nothing at all
     * <p>
     * Deferred rather than evaluated eagerly, because the supplier drains: asking at assembly
     * time would take the images before the tool that captures them had run, and strand them
     * for the following turn. A failure to collect is swallowed -- an answer that arrived
     * perfectly well should not be replaced by an error about the picture beside it.
     */
    private Flux<String> screenshotFrames(Supplier<List<Screenshot>> screenshots) {
        return Flux.defer(() -> {
            try {
                return Flux.fromIterable(screenshots.get()).map(this::screenshot);
            }
            catch (RuntimeException ex) {
                logger.error("Could not collect the screenshots for this turn; answering without them", ex);
                return Flux.empty();
            }
        });
    }

    /**
     * @param captured one page the browser sub-agent captured
     * @return the frame carrying it
     * <p>
     * Its own event name rather than a Converse image content block: this is not something the
     * model produced, and both consumers here skip event names they do not know, so adding one
     * costs nothing to a client that has not learned it yet.
     */
    private String screenshot(Screenshot captured) {
        var body = objectMapper.createObjectNode();
        body.put("url", captured.url());
        body.put("width", captured.width());
        body.put("height", captured.height());
        body.put("dataUrl", captured.dataUrl());
        return event("screenshot", body);
    }

    private String messageStart() {
        var body = objectMapper.createObjectNode();
        body.put("role", "assistant");
        return event("messageStart", body);
    }

    private String contentBlockDelta(String text) {
        var delta = objectMapper.createObjectNode();
        delta.put("text", text);
        var body = objectMapper.createObjectNode();
        body.put("contentBlockIndex", CONTENT_BLOCK_INDEX);
        body.set("delta", delta);
        return event("contentBlockDelta", body);
    }

    private String contentBlockStop() {
        var body = objectMapper.createObjectNode();
        body.put("contentBlockIndex", CONTENT_BLOCK_INDEX);
        return event("contentBlockStop", body);
    }

    private String messageStop() {
        var body = objectMapper.createObjectNode();
        body.put("stopReason", "end_turn");
        return event("messageStop", body);
    }

    /**
     * @param failure what went wrong after the response had already begun
     * @return an error frame naming both the message and the type
     * <p>
     * Both fields are required by the test client, which reports a streamed error only when it
     * finds {@code error} and {@code error_type} together. The type doubles as the message when
     * the exception carried none, so the field is never null.
     */
    private String error(Throwable failure) {
        var type = failure.getClass().getSimpleName();
        var frame = objectMapper.createObjectNode();
        frame.put("error", failure.getMessage() == null ? type : failure.getMessage());
        frame.put("error_type", type);
        return objectMapper.writeValueAsString(frame);
    }

    /**
     * @param name the Converse event name
     * @param body what that event carries
     * @return the frame payload, wrapped in the {@code event} envelope every Converse frame has
     */
    private String event(String name, JsonNode body) {
        var envelope = objectMapper.createObjectNode();
        envelope.set(name, body);
        var frame = objectMapper.createObjectNode();
        frame.set("event", envelope);
        // Jackson 3 exceptions are unchecked, so there is nothing to catch here.
        return objectMapper.writeValueAsString(frame);
    }

}
