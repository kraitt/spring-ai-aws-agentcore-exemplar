package com.amazonaws.guidance.customersupport.testclient.supervisor;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResponseValidityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ResponseValidity validityOf(String body) {
        return ResponseValidity.of(body, MAPPER);
    }

    @Test
    void acceptsWhatTheJavaSupervisorAnswersWith() {
        // Its controller returns Map.of("response", ...), so this is the shape that decides
        // whether the check passes against this repository's deployment.
        var validity = validityOf("{\"response\":\"Your ProMax Laptop was delivered on 10/25/24.\"}");

        assertThat(validity.valid()).isTrue();
        assertThat(validity.issues()).isEmpty();
    }

    @Test
    void acceptsAnyOfTheSixKeysTheHelperCountsAsAnAnswer() {
        for (var key : new String[] { "response", "message", "output", "text", "result", "answer" }) {
            assertThat(validityOf("{\"%s\":\"hello\"}".formatted(key)).valid()).as(key).isTrue();
        }
    }

    @Test
    void rejectsABodyNamingItsAnswerSomethingElse() {
        var validity = validityOf("{\"reply\":\"hello\"}");

        assertThat(validity.valid()).isFalse();
        assertThat(validity.firstIssue())
            .isEqualTo("Response does not contain expected text fields (response/message/output/text/result/answer)");
    }

    @Test
    void rejectsAnAbsentBody() {
        assertThat(validityOf(null).firstIssue()).isEqualTo("Response body is empty");
        assertThat(validityOf("").firstIssue()).isEqualTo("Response body is empty");
    }

    @Test
    void rejectsAnEmptyObjectAsEmptyRatherThanAsMissingItsAnswer() {
        // "Empty" is the more useful of the two things to say about {}, so the check returns
        // before asking which keys are present.
        var validity = validityOf("{}");

        assertThat(validity.valid()).isFalse();
        assertThat(validity.issues()).containsExactly("Response body is empty");
    }

    @Test
    void rejectsABodyCarryingAnError() {
        var validity = validityOf("{\"response\":\"...\",\"error\":\"the model timed out\"}");

        assertThat(validity.valid()).isFalse();
        assertThat(validity.firstIssue()).isEqualTo("Response contains error: the model timed out");
    }

    @Test
    void doesNotAlsoFaultAnErrorBodyForNamingNoAnswer() {
        // The helper adds the missing-keys issue only when nothing else was wrong.
        var validity = validityOf("{\"error\":\"the model timed out\"}");

        assertThat(validity.issues()).containsExactly("Response contains error: the model timed out");
    }

    @Test
    void rejectsAFailingStatusCodeInTheBody() {
        var validity = validityOf("{\"statusCode\":502,\"response\":\"...\"}");

        assertThat(validity.valid()).isFalse();
        assertThat(validity.firstIssue()).isEqualTo("Response has error status code: 502");
    }

    @Test
    void acceptsAStatusCodeThatIsNotAFailure() {
        assertThat(validityOf("{\"statusCode\":200,\"response\":\"ok\"}").valid()).isTrue();
        // A statusCode of 0 is an absent one rather than a failing one, so the comparison is
        // skipped rather than reading it as a status below 400.
        assertThat(validityOf("{\"statusCode\":0,\"response\":\"ok\"}").valid()).isTrue();
    }

    @Test
    void acceptsAStreamThatCarriedModelOutput() {
        // Not JSON, so the helper wraps it as raw_content and takes its streaming branch.
        var sse = """
                data: {"event":{"messageStart":{"role":"assistant"}}}

                data: {"event":{"contentBlockDelta":{"delta":{"text":"Hello"}}}}
                """;

        assertThat(validityOf(sse).valid()).isTrue();
    }

    @Test
    void rejectsAStreamThatCarriedAnError() {
        var sse = "data: {\"error\": \"runtime unavailable\", \"error_type\": \"ServiceError\"}\n";

        var validity = validityOf(sse);

        assertThat(validity.valid()).isFalse();
        assertThat(validity.firstIssue()).isEqualTo("Streaming response contains error: runtime unavailable");
    }

    @Test
    void rejectsUnparseableTextThatIsNotAStreamAtAll() {
        var validity = validityOf("<html><body>502 Bad Gateway</body></html>");

        assertThat(validity.valid()).isFalse();
        assertThat(validity.firstIssue())
            .isEqualTo("Response does not contain expected text fields (response/message/output/text/result/answer)");
    }

    @Test
    void rejectsAStreamCarryingNeitherOutputNorAnError() {
        // "data:" alone is not evidence the model said anything.
        assertThat(validityOf("data: {\"event\":{\"metadata\":{}}}\n").valid()).isFalse();
    }

    @Test
    void findsNoErrorInAStreamThatShoutsItsFieldNames() {
        // The guard lower-cases the body and the extraction does not, so an upper-cased error
        // frame passes the guard and then matches nothing. Nothing is appended there, leaving
        // the body to be faulted for naming no answer -- so the verdict is still a failure,
        // but the reason is the unhelpful one.
        var shouted = "data: {\"ERROR\": \"runtime unavailable\", \"ERROR_TYPE\": \"ServiceError\"}\n";

        var validity = validityOf(shouted);

        assertThat(validity.valid()).isFalse();
        assertThat(validity.firstIssue())
            .isEqualTo("Response does not contain expected text fields (response/message/output/text/result/answer)");
    }

    @Test
    void rendersANonTextualErrorAsItsJson() {
        var validity = validityOf("{\"error\":{\"code\":429}}");

        assertThat(validity.firstIssue()).isEqualTo("Response contains error: {\"code\":429}");
    }

    @Test
    void rejectsJsonThatIsNotAnObject() {
        // Reported as a verdict rather than crashing on a shape the check did not expect: a
        // crash would say nothing more about the supervisor.
        assertThat(validityOf("[1, 2, 3]").valid()).isFalse();
        assertThat(validityOf("\"just a string\"").valid()).isFalse();
    }
}
