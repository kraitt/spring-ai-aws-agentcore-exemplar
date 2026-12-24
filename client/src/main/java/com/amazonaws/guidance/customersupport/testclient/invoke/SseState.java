package com.amazonaws.guidance.customersupport.testclient.invoke;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The cross-frame state a server-sent event stream needs: text blocks arrive as deltas that
 * must be accumulated by index, and tool results name only the id of the call they answer,
 * so the call has to be remembered to give the result a name.
 *
 */
class SseState {

    /** How much of a tool input or result to show. */
    private static final int DISPLAY_LIMIT = 500;

    private static final String UNKNOWN_TOOL = "unknown";

    private final ObjectMapper objectMapper;

    private final InvocationEventListener listener;

    private final Set<String> toolsCalled;

    private final List<String> collected;

    /** Partial text by content block index, ordered so blocks read out in index order. */
    private final Map<Integer, StringBuilder> contentBlocks = new TreeMap<>();

    /** Tool use id to tool name, so a later tool result can be given a name. */
    private final Map<String, String> toolNamesById = new HashMap<>();

    private String finalResult;

    SseState(ObjectMapper objectMapper, InvocationEventListener listener, Set<String> toolsCalled,
            List<String> collected) {
        this.objectMapper = objectMapper;
        this.listener = listener;
        this.toolsCalled = toolsCalled;
        this.collected = collected;
    }

    /** @param data one frame's payload, with the {@code data: } prefix already removed */
    void accept(String data) {
        JsonNode frame;
        try {
            frame = objectMapper.readTree(data);
        }
        catch (JsonProcessingException ex) {
            listener.onMalformedFrame(data, ex);
            return;
        }
        if (!frame.isObject()) {
            return;
        }

        var event = frame.get("event");
        if (event != null && event.isObject()) {
            acceptEvent(event);
        }

        var message = frame.get("message");
        if (message != null && message.isObject()) {
            acceptMessage(message, data);
        }
    }

    String finalResult() {
        return finalResult;
    }

    private void acceptEvent(JsonNode event) {
        if (event.has("messageStart")) {
            // A new message supersedes whatever was accumulating, so the blocks collected for
            // the previous one are dropped rather than run together with it.
            contentBlocks.clear();
        }
        else if (event.has("contentBlockDelta")) {
            var delta = event.get("contentBlockDelta");
            var index = delta.path("contentBlockIndex").asInt();
            var text = delta.path("delta").path("text").asText("");
            contentBlocks.computeIfAbsent(index, key -> new StringBuilder()).append(text);
            if (!text.isEmpty()) {
                // Announced as it arrives as well as accumulated: the accumulation is what the
                // result is built from, this is what lets the console show the answer being
                // written rather than all of it at the block's end.
                listener.onTextDelta(text);
            }
        }
        else if (event.has("contentBlockStop")) {
            var index = event.get("contentBlockStop").path("contentBlockIndex").asInt();
            var block = contentBlocks.get(index);
            if (block != null) {
                var text = block.toString().strip();
                if (!text.isEmpty()) {
                    listener.onText(text);
                    collected.add(text);
                }
            }
        }
        else if (event.has("contentBlockStart")) {
            var start = event.get("contentBlockStart").path("start").path("toolUse");
            var name = start.path("name").asText("");
            if (!name.isEmpty() && toolsCalled.add(name)) {
                listener.onToolUse(name, "");
            }
        }
        else if (event.has("screenshot")) {
            // Not a Converse frame. The supervisor's browser tool captures pages the model
            // never sees, and sends each one on its own frame between the text block closing
            // and the message stopping.
            var shot = event.get("screenshot");
            listener.onScreenshot(text(shot, "url"), integer(shot, "width"), integer(shot, "height"),
                    text(shot, "dataUrl"));
        }
        else if (event.has("messageStop")) {
            var stopReason = event.get("messageStop").path("stopReason").asText("");
            listener.onMessageStop(stopReason);
        }
    }

    private void acceptMessage(JsonNode message, String raw) {
        var role = message.path("role").asText("");
        if ("assistant".equals(role)) {
            for (JsonNode content : message.path("content")) {
                var toolUse = content.get("toolUse");
                if (toolUse == null) {
                    continue;
                }
                var name = toolUse.path("name").asText(UNKNOWN_TOOL);
                var id = toolUse.path("toolUseId").asText("");
                toolNamesById.put(id, name);
                toolsCalled.add(name);

                var input = toolUse.path("input");
                var query = input.path("query").isTextual() ? input.path("query").asText() : input.toString();
                listener.onToolUse(name, truncate(query));
            }
            collected.add(raw);
        }
        else if ("user".equals(role)) {
            for (JsonNode content : message.path("content")) {
                var toolResult = content.get("toolResult");
                if (toolResult == null) {
                    continue;
                }
                var id = toolResult.path("toolUseId").asText("");
                var status = toolResult.path("status").asText("");
                var name = toolNamesById.getOrDefault(id, UNKNOWN_TOOL);

                var text = "";
                for (JsonNode resultContent : toolResult.path("content")) {
                    if (resultContent.has("text")) {
                        text = resultContent.get("text").asText();
                        break;
                    }
                }
                listener.onToolResult(name, status, truncate(text));
            }
        }
    }

    /** @return the field as text, or null when it is absent or not a string */
    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        return value.isTextual() ? value.asText() : null;
    }

    /** @return the field as a number, or null when it is absent or not one */
    private static Integer integer(JsonNode node, String field) {
        var value = node.path(field);
        return value.isIntegralNumber() ? value.asInt() : null;
    }

    private static String truncate(String value) {
        return value.length() > DISPLAY_LIMIT ? value.substring(0, DISPLAY_LIMIT) + "..." : value;
    }
}
