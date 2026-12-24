package com.amazonaws.guidance.customersupport.testclient.invoke;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns a runtime response body into {@link InvocationResult}, raising {@link
 * InvocationEventListener} callbacks along the way.
 *
 * <p>
 * Three body shapes are handled: server-sent event frames, a JSON object carrying the answer
 * under one of several keys, and a JSON array of text chunks.
 */
@Component
public class InvocationEventParser {

    /**
     * The field name only. The single space that usually follows the colon is optional -- the
     * specification allows it and strips it -- and Spring's own {@code SseEmitter} omits it, so
     * matching on the colon and trimming the space separately reads both.
     */
    private static final String SSE_PREFIX = "data:";

    /** Keys the answer may sit under, most specific first. Ported from {@code extract_response_text}. */
    private static final List<String> TEXT_KEYS = List.of("response", "result", "text", "message", "output");

    private final ObjectMapper objectMapper;

    public InvocationEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @param body the response body; consumed but not closed, the caller owns it
     * @param listener notified as frames are read
     * @return what the invocation produced
     * @throws UncheckedIOException when the body cannot be read
     */
    public InvocationResult parse(InputStream body, InvocationEventListener listener) {
        var collected = new ArrayList<String>();
        var toolsCalled = new LinkedHashSet<String>();
        var state = new SseState(objectMapper, listener, toolsCalled, collected);

        try (var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                if (line.startsWith(SSE_PREFIX)) {
                    var data = line.substring(SSE_PREFIX.length());
                    // Exactly one leading space is the delimiter and belongs to the framing;
                    // any beyond it are the payload's own.
                    if (data.startsWith(" ")) {
                        data = data.substring(1);
                    }
                    listener.onSseFrame(data);
                    state.accept(data);
                }
                else {
                    listener.onNonSseLine(line);
                    var text = extractText(line, listener);
                    listener.onText(text);
                    collected.add(text);
                }
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Failed to read the invocation response body", ex);
        }

        return new InvocationResult(String.join("\n", collected), state.finalResult(), Set.copyOf(toolsCalled));
    }

    /**
     * Decodes a non-SSE body into displayable text.
     * <p>
     * The array branch is what keeps a chunked answer readable: an agent that returns its text
     * as a list of chunks would otherwise be printed as raw JSON.
     */
    private String extractText(String line, InvocationEventListener listener) {
        JsonNode node;
        try {
            node = objectMapper.readTree(line);
        }
        catch (JsonProcessingException ex) {
            listener.onMalformedFrame(line, ex);
            return line;
        }

        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isArray()) {
            var joined = new StringBuilder();
            node.forEach(element -> joined.append(element.isTextual() ? element.asText() : element.toString()));
            return joined.toString();
        }
        if (node.isObject()) {
            for (String key : TEXT_KEYS) {
                var value = node.get(key);
                if (value != null && value.isTextual()) {
                    return value.asText();
                }
            }
            return node.toPrettyString();
        }
        return line;
    }
}
