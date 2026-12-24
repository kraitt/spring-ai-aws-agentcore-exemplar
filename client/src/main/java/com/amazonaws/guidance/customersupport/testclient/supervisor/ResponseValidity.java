package com.amazonaws.guidance.customersupport.testclient.supervisor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Whether what a runtime answered with looks like an answer.
 *
 * <p>
 * A structural check and nothing more: it never reads what the agent said, only that it said
 * something in a shape that carries an answer rather than an error. What counts is a body that
 * parses, is not empty, carries no {@code error} field and no failing {@code statusCode}, and
 * names its answer with one of six keys -- or, when the body is not JSON at all, is a
 * server-sent event stream with model output in it.
 *
 * <p>
 * Parsing happens in two steps: JSON when it can be, and the raw text otherwise. Both paths
 * matter, which is why this takes the body as it came off the wire and parses it itself.
 *
 * @param valid whether the body passed every check
 * @param issues what was wrong with it, empty when nothing was
 */
public record ResponseValidity(boolean valid, List<String> issues) {

    /** The keys any one of which counts as the agent's answer. */
    private static final List<String> ANSWER_KEYS = List.of("response", "message", "output", "text", "result",
            "answer");

    /** What a server-sent event stream that carried model output says somewhere in it. */
    private static final List<String> STREAMED_OUTPUT_MARKERS = List.of("contentBlockDelta", "messageStart");

    /** Pulls the message out of an error frame. */
    private static final Pattern STREAMED_ERROR = Pattern.compile("\"error\":\\s*\"([^\"]+)\"");

    /**
     * @param body the response body as it came off the wire
     * @param mapper the JSON reader
     * @return what is wrong with it, if anything
     */
    public static ResponseValidity of(String body, ObjectMapper mapper) {
        // Nothing is parsed when there was no content at all: an absent body is empty, which
        // is the first thing worth saying about it.
        if (body == null || body.isEmpty()) {
            return invalid("Response body is empty");
        }

        JsonNode parsed;
        try {
            parsed = mapper.readTree(body);
        }
        catch (Exception ex) {
            parsed = null;
        }

        // A body that would not parse is treated as raw text, which is the only way the
        // streaming branch is ever reached.
        if (parsed == null || !parsed.isObject()) {
            // Non-object JSON -- an array, a bare string -- reaches this too. Treating those
            // as a body with no recognised fields reports what is wrong with them without
            // pretending they might have been an answer.
            return parsed != null && !parsed.isObject() ? invalid(missingAnswerKeys()) : rawContent(body);
        }
        if (parsed.isEmpty()) {
            // An empty object is "empty" rather than "missing its answer", which is the more
            // useful of the two things to say, so nothing else is looked at.
            return invalid("Response body is empty");
        }

        var issues = new ArrayList<String>();
        if (parsed.has("error")) {
            issues.add("Response contains error: " + describe(parsed.get("error")));
        }
        var statusCode = parsed.get("statusCode");
        // Guarded on the value being a number, and on it not being zero: a statusCode of 0 is
        // an absent one rather than a failing one.
        if (statusCode != null && statusCode.isNumber() && statusCode.asInt() != 0 && statusCode.asInt() >= 400) {
            issues.add("Response has error status code: " + statusCode.asInt());
        }

        // Reachable only for an agent that answered with a JSON object having a raw_content
        // field of its own, since a body that parsed did not go through the helper's fallback.
        if (parsed.hasNonNull("raw_content") && parsed.get("raw_content").isTextual()) {
            var streamed = streamedContent(parsed.get("raw_content").textValue());
            if (streamed != null) {
                return streamed;
            }
        }

        if (!hasAnswerKey(parsed) && issues.isEmpty()) {
            // Only when nothing else was wrong: a body already known to carry an error is not
            // also faulted for carrying no answer.
            issues.add(missingAnswerKeys());
        }
        return new ResponseValidity(issues.isEmpty(), List.copyOf(issues));
    }

    /**
     * @param body a response body that would not parse as JSON
     * @return the verdict on it read as raw text
     */
    private static ResponseValidity rawContent(String body) {
        var streamed = streamedContent(body);
        // raw_content is not one of the six answer keys, so a body that is neither valid
        // streaming output nor a streamed error falls through to the same complaint as a JSON
        // object naming its answer something unexpected.
        return streamed != null ? streamed : invalid(missingAnswerKeys());
    }

    /**
     * @param rawContent the unparsed body
     * @return the verdict when this is a server-sent event stream, null when it is not one and
     * the caller should carry on
     */
    private static ResponseValidity streamedContent(String rawContent) {
        if (!rawContent.contains("data:")) {
            return null;
        }
        var lowered = rawContent.toLowerCase(Locale.ROOT);
        if (lowered.contains("\"error\"") && lowered.contains("\"error_type\"")) {
            // Matched against the body as it was sent, not the lower-cased copy the guard
            // above used, so an error frame shouting its field names is detected and then not
            // extracted. Nothing is appended when the pattern misses, leaving the body to be
            // faulted for naming no answer instead.
            var matcher = STREAMED_ERROR.matcher(rawContent);
            return matcher.find() ? invalid("Streaming response contains error: " + matcher.group(1)) : null;
        }
        if (STREAMED_OUTPUT_MARKERS.stream().anyMatch(rawContent::contains)) {
            // A valid stream is accepted here and now, whatever else was found earlier.
            return new ResponseValidity(true, List.of());
        }
        return null;
    }

    private static boolean hasAnswerKey(JsonNode body) {
        return ANSWER_KEYS.stream().anyMatch(body::has);
    }

    /**
     * @param value whatever the agent put under {@code error}
     * @return the string itself when it is one, and its JSON otherwise
     */
    private static String describe(JsonNode value) {
        return value.isTextual() ? value.textValue() : value.toString();
    }

    private static String missingAnswerKeys() {
        return "Response does not contain expected text fields (response/message/output/text/result/answer)";
    }

    private static ResponseValidity invalid(String issue) {
        return new ResponseValidity(false, List.of(issue));
    }

    /** @return the first issue found, for a caller that reports only one -- as the script does */
    public String firstIssue() {
        return issues.isEmpty() ? "Unknown error" : issues.getFirst();
    }
}
