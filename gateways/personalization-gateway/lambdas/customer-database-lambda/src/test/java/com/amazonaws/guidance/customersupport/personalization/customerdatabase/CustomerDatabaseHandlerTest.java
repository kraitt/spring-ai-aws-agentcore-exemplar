package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomerDatabaseHandlerTest {

  private static final String PROFILE_TOOL = "customer-database___get_profile";
  private static final String INSIGHTS_TOOL = "customer-database___get_similar_insights";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final CustomerDatabaseHandler handler = new CustomerDatabaseHandler();

  @Test
  void rendersTheProfileOfAKnownCustomer() {
    assertEquals("""
        Customer Profile for cust007:
        Age: 26
        Gender: male
        Income: 50000-70000
        Location: los angeles
        Marital Status: single
        Preferred Category: headphones
        Price Range: medium
        Preferred Brand: sony
        Loyalty Tier: silver""",
        result(Map.of("customer_id", "cust007"), PROFILE_TOOL));
  }

  @Test
  void looksCustomersUpIgnoringCase() {
    assertEquals(result(Map.of("customer_id", "cust007"), PROFILE_TOOL),
        result(Map.of("customer_id", "CUST007"), PROFILE_TOOL));
  }

  @Test
  void namesEveryTraitSharedWithTheTargetCustomer() {
    assertEquals("""
        Similar Customer Insights for cust007:

        1. Customer cust002:
           - Preferred Category: watch
           - Price Range: medium
           - Preferred Brand: fitbit
           - Loyalty Tier: silver
           - Similarity: similar price range (medium), same loyalty tier (silver)
           - Insight: Similar customer prefers fitbit brand in watch category

        2. Customer cust003:
           - Preferred Category: headphones
           - Price Range: low
           - Preferred Brand: generic
           - Loyalty Tier: bronze
           - Similarity: shared preference for headphones
           - Insight: Similar customer prefers generic brand in headphones category

        3. Customer cust006:
           - Preferred Category: speaker
           - Price Range: medium
           - Preferred Brand: sonos
           - Loyalty Tier: gold
           - Similarity: similar price range (medium)
           - Insight: Similar customer prefers sonos brand in speaker category

        4. Customer cust009:
           - Preferred Category: speaker
           - Price Range: medium
           - Preferred Brand: jbl
           - Loyalty Tier: silver
           - Similarity: similar price range (medium), same loyalty tier (silver)
           - Insight: Similar customer prefers jbl brand in speaker category""",
        result(Map.of("customer_id", "cust007"), INSIGHTS_TOOL));
  }

  @Test
  void neverReportsTheTargetCustomerAsSimilarToThemselves() {
    assertEquals("""
        Similar Customer Insights for cust005:

        1. Customer cust003:
           - Preferred Category: headphones
           - Price Range: low
           - Preferred Brand: generic
           - Loyalty Tier: bronze
           - Similarity: similar price range (low), same loyalty tier (bronze)
           - Insight: Similar customer prefers generic brand in headphones category""",
        result(Map.of("customer_id", "cust005"), INSIGHTS_TOOL));
  }

  @Test
  void reportsUnknownCustomersFromBothTools() {
    assertEquals("Customer nope not found", result(Map.of("customer_id", "nope"), PROFILE_TOOL));
    assertEquals("Customer nope not found", result(Map.of("customer_id", "nope"), INSIGHTS_TOOL));
  }

  @Test
  void acceptsAnUnprefixedToolName() {
    assertTrue(result(Map.of("customer_id", "cust007"), "get_profile")
        .startsWith("Customer Profile for cust007:"));
  }

  @Test
  void rejectsInvocationsWithoutAToolName() {
    assertBadRequest(Map.of("customer_id", "cust007"), null, "No tool name provided in context");
  }

  @Test
  void rejectsInvocationsWithoutACustomerId() {
    assertBadRequest(Map.of(), PROFILE_TOOL, "customer_id is required");
  }

  @Test
  void rejectsUnknownTools() {
    assertBadRequest(Map.of("customer_id", "cust007"), "customer-database___get_orders",
        "Unknown tool: get_orders (full: customer-database___get_orders)");
  }

  private void assertBadRequest(Map<String, Object> event, String toolName, String expectedError) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(toolName));

    assertEquals(400, response.get("statusCode"));
    assertEquals(expectedError, body(response).get("error").asText());
  }

  private String result(Map<String, Object> event, String toolName) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(toolName));
    assertEquals(200, response.get("statusCode"));
    return body(response).get("result").asText();
  }

  private static JsonNode body(Map<String, Object> response) {
    try {
      return MAPPER.readTree(String.valueOf(response.get("body")));
    } catch (Exception e) {
      throw new AssertionError("Response body was not valid JSON", e);
    }
  }
}
