package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One chunk retrieved from the Knowledge Base.
 *
 * @param content the chunk text
 * @param score the relevance score the vector search assigned to the chunk
 * @param metadata the metadata ingested alongside the chunk, as plain JSON-serializable values
 */
public record KnowledgeBaseResult(String content, double score, Map<String, Object> metadata) {

  public KnowledgeBaseResult {
    metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
  }

  /** Renders the result as the JSON object shape the {@code query_knowledge_base} tool returns. */
  Map<String, Object> asToolResult() {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("content", content);
    result.put("score", score);
    result.put("metadata", metadata);
    return result;
  }
}
