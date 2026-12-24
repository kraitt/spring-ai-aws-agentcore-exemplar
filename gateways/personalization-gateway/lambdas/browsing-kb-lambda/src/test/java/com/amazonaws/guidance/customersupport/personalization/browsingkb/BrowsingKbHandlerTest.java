package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrowsingKbHandlerTest {

  private static final String TOOL = "browsing-kb___get_browsing_behavior";
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final RecordingKnowledgeBase knowledgeBase = new RecordingKnowledgeBase();
  private final BrowsingKbHandler handler = new BrowsingKbHandler(knowledgeBase);

  @Test
  void rendersRetrievedSessionsWithTheirScores() {
    knowledgeBase.sessions = List.of(
        new BrowsingSession("viewed laptop-pro, compared with laptop-air", 0.8421),
        new BrowsingSession("read reviews for noise-cancelling headphones", 0.5));

    JsonNode body = invoke(Map.of("customer_id", "cust007"), TOOL);

    assertEquals("""
        Browsing Behavior for cust007 (last 2 sessions):
        1. viewed laptop-pro, compared with laptop-air
           Relevance Score: 0.842

        2. read reviews for noise-cancelling headphones
           Relevance Score: 0.500""", body.get("result").asText());
  }

  @Test
  void queriesTheKnowledgeBaseForTheRequestedCustomerAndLimit() {
    invoke(Map.of("customer_id", "cust007", "limit", 3), TOOL);

    assertEquals("cust007", knowledgeBase.customerIds.get(0));
    assertEquals(3, knowledgeBase.limits.get(0));
  }

  @Test
  void defaultsToFiveSessionsAndAcceptsStringLimits() {
    invoke(Map.of("customer_id", "cust007"), TOOL);
    invoke(Map.of("customer_id", "cust007", "limit", "2"), TOOL);

    assertEquals(List.of(BrowsingKbHandler.DEFAULT_LIMIT, 2), knowledgeBase.limits);
  }

  @Test
  void reportsAnEmptyKnowledgeBaseAsNoBrowsingBehavior() {
    JsonNode body = invoke(Map.of("customer_id", "cust007"), TOOL);

    assertEquals("No browsing behavior found for customer cust007", body.get("result").asText());
  }

  @Test
  void acceptsAnUnprefixedToolName() {
    invoke(Map.of("customer_id", "cust007"), "get_browsing_behavior");

    assertEquals(1, knowledgeBase.customerIds.size());
  }

  @Test
  void rejectsInvocationsWithoutAToolName() {
    assertBadRequest(Map.of("customer_id", "cust007"), null,
        "No tool name provided in context");
  }

  @Test
  void rejectsInvocationsWithoutACustomerId() {
    assertBadRequest(Map.of(), TOOL, "customer_id is required");
  }

  @Test
  void rejectsUnknownTools() {
    assertBadRequest(Map.of("customer_id", "cust007"), "browsing-kb___get_purchase_history",
        "Unknown tool: get_purchase_history (full: browsing-kb___get_purchase_history)");
  }

  @Test
  void reportsFailuresAsFiveHundred() {
    Map<String, Object> response = handler.handleRequest(
        Map.of("customer_id", "cust007", "limit", "not-a-number"), new TestContext(TOOL));

    assertEquals(500, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body")).contains("error"));
  }

  private void assertBadRequest(Map<String, Object> event, String toolName, String expectedError) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(toolName));

    assertEquals(400, response.get("statusCode"));
    assertEquals(expectedError, body(response).get("error").asText());
    assertTrue(knowledgeBase.customerIds.isEmpty(), "Knowledge Base should not be queried");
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
  private static final class RecordingKnowledgeBase implements BrowsingKnowledgeBase {

    private final List<String> customerIds = new ArrayList<>();
    private final List<Integer> limits = new ArrayList<>();
    private List<BrowsingSession> sessions = List.of();

    @Override
    public List<BrowsingSession> sessions(String customerId, int limit) {
      customerIds.add(customerId);
      limits.add(limit);
      return sessions;
    }
  }
}
