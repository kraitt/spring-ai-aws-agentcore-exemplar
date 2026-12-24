package com.amazonaws.guidance.customersupport.frontend.memory;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Makes one extracted record readable.
 *
 * <p>
 * The strategies do not agree on a shape, and nothing in the API says so. {@code FactExtractor}
 * writes a sentence. {@code PreferenceLearner} writes a JSON object whose {@code preference}
 * field is the sentence and whose {@code context} field is the reasoning that produced it.
 * Passing the second one through as it stands would put a wall of escaped JSON into a panel
 * that exists to show a customer, in their own words, what the assistant remembers about them.
 *
 * <p>
 * Normalised here rather than in the browser so that the endpoint's shape means one thing, and
 * so the parsing sits next to the comment explaining why it is needed.
 */
@Component
public class RecordContent {

    /** The field {@code PreferenceLearner} puts the readable sentence in. */
    private static final String PREFERENCE = "preference";

    /** The field it puts the topic tags in. */
    private static final String CATEGORIES = "categories";

    private final ObjectMapper objectMapper;

    public RecordContent(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @param content what the strategy wrote, possibly null
     * @return the readable line and its categories
     * <p>
     * Anything unrecognised is passed through rather than dropped. A record whose shape is not
     * known here is still something AgentCore extracted, and hiding it would understate what
     * memory holds -- which is the same failure as showing an unreadable memory as an empty one,
     * only quieter.
     */
    public Readable read(String content) {
        if (content == null || content.isBlank()) {
            return new Readable("", List.of());
        }

        JsonNode document;
        try {
            document = objectMapper.readTree(content);
        }
        catch (JacksonException ex) {
            // A sentence, which is what most strategies write.
            return new Readable(content, List.of());
        }

        var preference = document.path(PREFERENCE).stringValue(null);
        if (preference == null || preference.isBlank()) {
            return new Readable(content, List.of());
        }
        return new Readable(preference, categoriesOf(document));
    }

    private static List<String> categoriesOf(JsonNode document) {
        var categories = document.path(CATEGORIES);
        if (!categories.isArray()) {
            return List.of();
        }
        return categories.valueStream()
                .map(node -> node.stringValue(null))
                .filter(value -> value != null && !value.isBlank())
                .toList();
    }

    /**
     * @param text the line to show
     * @param categories the topics the record was tagged with, empty when it carries none
     */
    public record Readable(String text, List<String> categories) {
    }

}
