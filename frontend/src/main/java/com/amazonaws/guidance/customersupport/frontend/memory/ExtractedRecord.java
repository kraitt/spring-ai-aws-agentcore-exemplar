package com.amazonaws.guidance.customersupport.frontend.memory;

import java.time.Instant;
import java.util.List;

/**
 * One thing AgentCore extracted about the customer and wrote into a namespace.
 *
 * @param id the record's id
 * @param text what it says, as a sentence. Strategies do not agree on a shape -- some write a
 * sentence and some write a JSON object around one -- so this is what {@link RecordContent} made
 * readable rather than the raw content
 * @param categories the topics the record was tagged with, empty for the strategies that tag
 * nothing
 * @param createdAt when it was extracted. Shown in the panel because extraction happens in the
 * background some time after the turn that caused it, and the timestamp is what tells someone
 * watching that a record is new
 */
public record ExtractedRecord(String id, String text, List<String> categories, Instant createdAt) {
}
