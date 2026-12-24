package com.amazonaws.guidance.customersupport.testclient.invoke;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class InvocationEventParserTest {

    private final InvocationEventParser parser = new InvocationEventParser(new ObjectMapper());

    private static InputStream fixture(String name) {
        return Objects.requireNonNull(InvocationEventParserTest.class.getResourceAsStream("/fixtures/" + name),
                "missing fixture " + name);
    }

    private static InputStream body(String content) {
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsTheResponseKeyOutOfTheObjectTheJavaSupervisorReturns() {
        var result = parser.parse(fixture("non-sse-object.log"), new InvocationEventListener() {
        });

        assertThat(result.text()).startsWith("Perfect! Here's the status of your recent orders:");
        // Decoded, not the literal two characters backslash-n that printing the raw body gives.
        assertThat(result.text()).contains("\n**1. Order #o001");
        assertThat(result.toolsCalled()).isEmpty();
    }

    @Test
    void joinsAChunkArrayIntoOneAnswer() {
        var result = parser.parse(fixture("non-sse-array.log"), new InvocationEventListener() {
        });

        // Without the array branch this body would print as raw JSON. Joining the chunks is
        // what makes it readable.
        assertThat(result.text()).startsWith("I'd be happy to help you check the status of your recent orders!");
        assertThat(result.text()).doesNotContain("[\"");
    }

    @Test
    void fallsBackThroughTheAlternativeTextKeys() {
        assertThat(parser.parse(body("{\"result\": \"from result\"}"), new InvocationEventListener() {
        }).text()).isEqualTo("from result");
        assertThat(parser.parse(body("{\"output\": \"from output\"}"), new InvocationEventListener() {
        }).text()).isEqualTo("from output");
    }

    @Test
    void prefersResponseWhenSeveralTextKeysArePresent() {
        var result = parser.parse(body("{\"text\": \"second\", \"response\": \"first\"}"),
                new InvocationEventListener() {
                });

        assertThat(result.text()).isEqualTo("first");
    }

    @Test
    void keepsAnObjectWithNoRecognisedKeyAsReadableJson() {
        var result = parser.parse(body("{\"unexpected\": 42}"), new InvocationEventListener() {
        });

        assertThat(result.text()).contains("unexpected").contains("42");
    }

    @Test
    void passesThroughABodyThatIsNotJsonAtAll() {
        var result = parser.parse(body("Internal Server Error"), new InvocationEventListener() {
        });

        assertThat(result.text()).isEqualTo("Internal Server Error");
    }

    @Test
    void reportsEachNonSseLineForLogging() {
        var lines = new java.util.ArrayList<String>();
        parser.parse(body("{\"response\": \"hi\"}"), new InvocationEventListener() {
            @Override
            public void onNonSseLine(String line) {
                lines.add(line);
            }
        });

        assertThat(lines).containsExactly("{\"response\": \"hi\"}");
    }

    @Test
    void skipsBlankLines() {
        var result = parser.parse(body("\n\n{\"response\": \"hi\"}\n\n"), new InvocationEventListener() {
        });

        assertThat(result.text()).isEqualTo("hi");
    }

    private static InputStream sseFixture(String name) throws Exception {
        try (var in = fixture(name)) {
            var stream = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.startsWith("#"))
                    .collect(java.util.stream.Collectors.joining("\n"));
            return body(stream);
        }
    }

    @Test
    void assemblesTextFromContentBlockDeltas() throws Exception {
        var result = parser.parse(sseFixture("sse-with-tools.txt"), new InvocationEventListener() {
        });

        assertThat(result.text()).contains("You have 3 orders and here are 2 laptops.");
    }

    @Test
    void collectsTheDistinctToolNamesTheModelInvoked() throws Exception {
        var result = parser.parse(sseFixture("sse-with-tools.txt"), new InvocationEventListener() {
        });

        assertThat(result.toolsCalled())
                .containsExactlyInAnyOrder("order_management_lookup", "product_recommendation_find");
    }

    @Test
    void correlatesToolResultsBackToTheToolThatWasCalled() throws Exception {
        var results = new java.util.ArrayList<String>();
        parser.parse(sseFixture("sse-with-tools.txt"), new InvocationEventListener() {
            @Override
            public void onToolResult(String toolName, String status, String resultText) {
                results.add(toolName + "|" + status + "|" + resultText);
            }
        });

        assertThat(results).containsExactly("order_management_lookup|success|3 orders found",
                "product_recommendation_find|success|2 laptops found");
    }

    @Test
    void reportsAPageTheSupervisorCaptured() {
        var seen = new java.util.ArrayList<String>();
        parser.parse(body("""
                data: {"event": {"screenshot": {"url": "https://example.com", "width": 1456, \
                "height": 819, "dataUrl": "data:image/png;base64,iVBORw=="}}}"""),
                new InvocationEventListener() {
                    @Override
                    public void onScreenshot(String url, Integer width, Integer height, String dataUrl) {
                        seen.add("%s|%d|%d|%s".formatted(url, width, height, dataUrl));
                    }
                });

        assertThat(seen).containsExactly("https://example.com|1456|819|data:image/png;base64,iVBORw==");
    }

    /**
     * The frame is the supervisor's own rather than a Converse one, so a field it did not send
     * has to read as absent instead of failing the frame -- and with it the answer it arrived
     * alongside.
     */
    @Test
    void toleratesAScreenshotFrameMissingItsDimensions() {
        var seen = new java.util.ArrayList<String>();
        parser.parse(body("""
                data: {"event": {"screenshot": {"dataUrl": "data:image/png;base64,iVBORw=="}}}"""),
                new InvocationEventListener() {
                    @Override
                    public void onScreenshot(String url, Integer width, Integer height, String dataUrl) {
                        seen.add("%s|%s|%s|%s".formatted(url, width, height, dataUrl));
                    }
                });

        assertThat(seen).containsExactly("null|null|null|data:image/png;base64,iVBORw==");
    }

    /** An older client that has not learned the frame must not choke on it. */
    @Test
    void leavesTheAnswerIntactWhenAScreenshotFrameIsIgnored() {
        var result = parser.parse(body("""
                data: {"event": {"messageStart": {"role": "assistant"}}}
                data: {"event": {"contentBlockDelta": {"contentBlockIndex": 0, "delta": {"text": "here"}}}}
                data: {"event": {"contentBlockStop": {"contentBlockIndex": 0}}}
                data: {"event": {"screenshot": {"dataUrl": "data:image/png;base64,iVBORw=="}}}
                data: {"event": {"messageStop": {"stopReason": "end_turn"}}}"""),
                new InvocationEventListener() {
                });

        assertThat(result.text()).isEqualTo("here");
    }

    @Test
    void reportsAToolResultItCannotCorrelate() {
        var results = new java.util.ArrayList<String>();
        parser.parse(body("""
                data: {"message": {"role": "user", "content": [{"toolResult": {"toolUseId": "orphan", \
                "status": "error", "content": [{"text": "boom"}]}}]}}"""), new InvocationEventListener() {
            @Override
            public void onToolResult(String toolName, String status, String resultText) {
                results.add(toolName + "|" + status + "|" + resultText);
            }
        });

        assertThat(results).containsExactly("unknown|error|boom");
    }

    @Test
    void reportsWhyTheModelStopped() throws Exception {
        var reasons = new java.util.ArrayList<String>();
        parser.parse(sseFixture("sse-with-tools.txt"), new InvocationEventListener() {
            @Override
            public void onMessageStop(String stopReason) {
                reasons.add(stopReason);
            }
        });

        assertThat(reasons).containsExactly("end_turn");
    }

    @Test
    void truncatesLongToolInputAndResultsForDisplay() {
        var longQuery = "q".repeat(600);
        var captured = new java.util.ArrayList<String>();
        parser.parse(body("""
                data: {"message": {"role": "assistant", "content": [{"toolUse": {"toolUseId": "tu-1", \
                "name": "order_management_lookup", "input": {"query": "%s"}}}]}}""".formatted(longQuery)),
                new InvocationEventListener() {
                    @Override
                    public void onToolUse(String toolName, String query) {
                        captured.add(query);
                    }
                });

        assertThat(captured).hasSize(1);
        assertThat(captured.getFirst()).hasSize(503).endsWith("...");
    }

    @Test
    void startsAFreshBlockAccumulatorOnEachMessage() {
        var texts = new java.util.ArrayList<String>();
        parser.parse(body("""
                data: {"event": {"contentBlockDelta": {"contentBlockIndex": 0, "delta": {"text": "first"}}}}
                data: {"event": {"messageStart": {"role": "assistant"}}}
                data: {"event": {"contentBlockDelta": {"contentBlockIndex": 0, "delta": {"text": "second"}}}}
                data: {"event": {"contentBlockStop": {"contentBlockIndex": 0}}}"""),
                new InvocationEventListener() {
                    @Override
                    public void onText(String text) {
                        texts.add(text);
                    }
                });

        // "first" was discarded by messageStart, which drops whatever was accumulating.
        assertThat(texts).containsExactly("second");
    }

    /**
     * What Spring actually writes. {@code SseEmitter} emits {@code data:} with no trailing
     * space, so a parser that insists on the space treats every frame as a non-SSE line and
     * accumulates nothing.
     */
    @Test
    void readsFramesWrittenWithNoSpaceAfterTheColon() {
        var result = parser.parse(body("""
                data:{"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":"hello"}}}}
                data:{"event":{"contentBlockStop":{"contentBlockIndex":0}}}
                """), new InvocationEventListener() {
        });

        // isEqualTo, not contains: a mis-prefixed frame falls through to the non-SSE branch,
        // which echoes the unparsed line back as "text" (its JSON fallback for bodies that
        // aren't valid JSON on their own). That raw line still contains the substring "hello",
        // so a contains() assertion passes even when the SSE branch is never entered and
        // proves nothing. isEqualTo only holds when the frame was actually decoded through
        // SseState's content-block accumulation.
        assertThat(result.text()).isEqualTo("hello");
    }

    /** The spec allows one optional space after the colon, so both spellings must work. */
    @Test
    void readsFramesWrittenWithASpaceAfterTheColon() {
        var result = parser.parse(body("""
                data: {"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":"hello"}}}}
                data: {"event":{"contentBlockStop":{"contentBlockIndex":0}}}
                """), new InvocationEventListener() {
        });

        assertThat(result.text()).isEqualTo("hello");
    }

    /** What lets the console show the answer being written rather than all of it at the end. */
    @Test
    void reportsEachTextDeltaAsItArrives() {
        var deltas = new java.util.ArrayList<String>();
        parser.parse(body("""
                data:{"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":"I'll get"}}}}
                data:{"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":" your orders."}}}}
                data:{"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":""}}}}
                data:{"event":{"contentBlockStop":{"contentBlockIndex":0}}}
                """), new InvocationEventListener() {
            @Override
            public void onTextDelta(String delta) {
                deltas.add(delta);
            }
        });

        // The empty delta is dropped: a delta carrying no text has nothing to show.
        assertThat(deltas).containsExactly("I'll get", " your orders.");
    }

    @Test
    void reportsAMalformedFrameInsteadOfSwallowingIt() {
        var bad = new java.util.ArrayList<String>();
        parser.parse(body("data: {not json"), new InvocationEventListener() {
            @Override
            public void onMalformedFrame(String line, Exception cause) {
                bad.add(line);
            }
        });

        assertThat(bad).containsExactly("{not json");
    }
}
