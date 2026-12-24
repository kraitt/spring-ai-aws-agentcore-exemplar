package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KbQueryHandlerTest {

  private static final String QUERY_TOOL = "kb-query___query_knowledge_base";
  private static final String SEARCH_TOOL = "kb-query___search_troubleshooting";
  private static final String FAQ_TOOL = "kb-query___get_faq";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final RecordingKnowledgeBase knowledgeBase = new RecordingKnowledgeBase();
  private final KbQueryHandler handler = new KbQueryHandler(knowledgeBase);

  @Test
  void returnsRetrievedChunksWithScoresAndMetadata() {
    knowledgeBase.results = List.of(new KnowledgeBaseResult(
        "Re-pair the device.", 0.84, Map.of("source", "headphones-guide.md")));

    JsonNode result = invoke(Map.of("query", "bluetooth pairing"), QUERY_TOOL).get("result");

    assertEquals(1, result.size());
    assertEquals("Re-pair the device.", result.get(0).get("content").asText());
    assertEquals(0.84, result.get(0).get("score").asDouble());
    assertEquals("headphones-guide.md", result.get(0).get("metadata").get("source").asText());
  }

  @Test
  void queriesTheKnowledgeBaseWithTheRequestedTextAndLimit() {
    invoke(Map.of("query", "bluetooth pairing", "max_results", 2), QUERY_TOOL);

    assertEquals(List.of("bluetooth pairing"), knowledgeBase.queries);
    assertEquals(List.of(2), knowledgeBase.maxResults);
  }

  @Test
  void defaultsToFiveResultsAndAcceptsStringLimits() {
    invoke(Map.of("query", "bluetooth pairing"), QUERY_TOOL);
    invoke(Map.of("query", "bluetooth pairing", "max_results", "3"), QUERY_TOOL);

    assertEquals(List.of(KbQueryHandler.DEFAULT_MAX_RESULTS, 3), knowledgeBase.maxResults);
  }

  @Test
  void searchesTheTopSolutionsForAProductAndIssue() {
    knowledgeBase.results = List.of(new KnowledgeBaseResult("Re-pair the device.", 0.84, Map.of()));

    JsonNode body = invoke(Map.of("product_name", "headphones", "issue_type", "bluetooth"),
        SEARCH_TOOL);

    assertEquals(List.of("headphones bluetooth troubleshooting"), knowledgeBase.queries);
    assertEquals(List.of(KbQueryHandler.TROUBLESHOOTING_MAX_RESULTS), knowledgeBase.maxResults);
    assertEquals("""
        Troubleshooting Guide for Headphones - Bluetooth Issues:

        Solution 1 (Confidence: 0.84):
        Re-pair the device.""", body.get("result").asText());
  }

  @Test
  void retrievesFaqEntriesForAProduct() {
    knowledgeBase.results = List.of(new KnowledgeBaseResult("Warranty lasts 2 years.", 0.9,
        Map.of()));

    JsonNode body = invoke(Map.of("product_name", "headphones"), FAQ_TOOL);

    assertEquals(List.of("headphones FAQ frequently asked questions"), knowledgeBase.queries);
    assertEquals(List.of(KbQueryHandler.FAQ_MAX_RESULTS), knowledgeBase.maxResults);
    assertEquals("""
        Frequently Asked Questions for Headphones:

        FAQ 1:
        Warranty lasts 2 years.""", body.get("result").asText());
  }

  @Test
  void acceptsAnUnprefixedToolName() {
    invoke(Map.of("query", "bluetooth pairing"), "query_knowledge_base");

    assertEquals(1, knowledgeBase.queries.size());
  }

  @Test
  void rejectsInvocationsWithoutAToolName() {
    assertBadRequest(Map.of("query", "bluetooth pairing"), null,
        "No tool name provided in context");
  }

  @Test
  void rejectsInvocationsWithoutTheRequiredArguments() {
    assertBadRequest(Map.of(), QUERY_TOOL, "query parameter is required");
    assertBadRequest(Map.of("product_name", "headphones"), SEARCH_TOOL,
        "product_name and issue_type are required");
    assertBadRequest(Map.of("issue_type", "bluetooth"), SEARCH_TOOL,
        "product_name and issue_type are required");
    assertBadRequest(Map.of(), FAQ_TOOL, "product_name is required");
  }

  @Test
  void rejectsUnknownTools() {
    assertBadRequest(Map.of("query", "bluetooth pairing"), "kb-query___list_products",
        "Unknown tool: list_products (full: kb-query___list_products)");
  }

  @Test
  void reportsRetrievalFailuresOfTheRawQueryAsFiveHundred() {
    knowledgeBase.failure = new IllegalStateException("Error querying knowledge base: throttled");

    Map<String, Object> response =
        handler.handleRequest(Map.of("query", "bluetooth"), new TestContext(QUERY_TOOL));

    assertEquals(500, response.get("statusCode"));
    assertEquals("Error querying knowledge base: throttled",
        body(response).get("error").asText());
  }

  @Test
  void reportsRetrievalFailuresOfTheGuidedToolsInsideTheAnswer() {
    knowledgeBase.failure = new IllegalStateException("Error querying knowledge base: throttled");

    assertEquals(
        "Error searching troubleshooting information: Error querying knowledge base: throttled",
        invoke(Map.of("product_name", "headphones", "issue_type", "bluetooth"), SEARCH_TOOL)
            .get("result").asText());
    assertEquals(
        "Error retrieving FAQ information: Error querying knowledge base: throttled",
        invoke(Map.of("product_name", "headphones"), FAQ_TOOL).get("result").asText());
  }

  @Test
  void reportsUnparseableArgumentsAsFiveHundred() {
    Map<String, Object> response = handler.handleRequest(
        Map.of("query", "bluetooth", "max_results", "not-a-number"), new TestContext(QUERY_TOOL));

    assertEquals(500, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body")).contains("error"));
  }

  private void assertBadRequest(Map<String, Object> event, String toolName, String expectedError) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(toolName));

    assertEquals(400, response.get("statusCode"));
    assertEquals(expectedError, body(response).get("error").asText());
    assertTrue(knowledgeBase.queries.isEmpty(), "Knowledge Base should not be queried");
  }

  private JsonNode invoke(Map<String, Object> event, String toolName) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(toolName));
    assertEquals(200, response.get("statusCode"));
    return body(response);
  }

  private static JsonNode body(Map<String, Object> response) {
    try {
      return MAPPER.readTree(String.valueOf(response.get("body")));
    } catch (Exception e) {
      throw new AssertionError("Response body was not valid JSON", e);
    }
  }

  /** Stands in for Bedrock, recording what the handler asked for. */
  private static final class RecordingKnowledgeBase implements TroubleshootingKnowledgeBase {

    private final List<String> queries = new ArrayList<>();
    private final List<Integer> maxResults = new ArrayList<>();
    private List<KnowledgeBaseResult> results = List.of();
    private RuntimeException failure;

    @Override
    public List<KnowledgeBaseResult> query(String query, int maxResults) {
      if (failure != null) {
        throw failure;
      }
      queries.add(query);
      this.maxResults.add(maxResults);
      return results;
    }
  }
}
