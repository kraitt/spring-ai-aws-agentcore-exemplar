package com.amazonaws.guidance.customersupport.frontend.memory;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers making one extracted record readable.
 *
 * <p>
 * The strategies do not agree on a shape. {@code FactExtractor} writes a sentence, and
 * {@code PreferenceLearner} writes a JSON object whose {@code preference} field is the sentence
 * and whose other fields are the reasoning behind it. Rendering the second one raw would put a
 * wall of JSON in a panel whose whole purpose is to show a customer what the assistant
 * remembers about them.
 */
class RecordContentTest {

    private final RecordContent content = new RecordContent(new ObjectMapper());

    @Test
    void leavesASentenceAsItIs() {
        var readable = content.read("The user has a Gold loyalty status.");

        assertThat(readable.text()).isEqualTo("The user has a Gold loyalty status.");
        assertThat(readable.categories()).isEmpty();
    }

    @Test
    void liftsThePreferenceOutOfWhatThePreferenceLearnerWrote() {
        var readable = content.read("""
                {"context":"The user explicitly requested a laptop recommendation.",\
                "preference":"Interested in getting a laptop recommendation",\
                "categories":["technology","laptops"]}""");

        assertThat(readable.text()).isEqualTo("Interested in getting a laptop recommendation");
    }

    @Test
    void keepsTheCategoriesAsTheirOwnField() {
        var readable = content.read("""
                {"preference":"Interested in getting a laptop recommendation",\
                "categories":["technology","laptops"]}""");

        assertThat(readable.categories()).containsExactly("technology", "laptops");
    }

    /**
     * Shown rather than dropped. A record whose shape is not recognised is still something
     * AgentCore extracted, and hiding it would understate what memory holds.
     */
    @Test
    void showsJsonItDoesNotRecogniseRatherThanHidingIt() {
        var readable = content.read("{\"something\":\"else\"}");

        assertThat(readable.text()).isEqualTo("{\"something\":\"else\"}");
    }

    @Test
    void survivesContentThatIsNotJsonAtAll() {
        var readable = content.read("{ not json");

        assertThat(readable.text()).isEqualTo("{ not json");
    }

    @Test
    void survivesARecordWithNoContent() {
        assertThat(content.read(null).text()).isEmpty();
    }

}
