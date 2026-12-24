package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SponsoredProductsHandlerTest {

  private static final String TARGET = "sponsored-products___";
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final SponsoredProductsHandler handler = new SponsoredProductsHandler();

  @Test
  void topRatedSortsByRatingThenReviewCount() {
    JsonNode data = invoke(SponsoredProductsHandler.TOP_RATED_TOOL, Map.of("limit", 4)).get("data");

    // sp017 and sp005 both sit at 4.9, so the review count breaks the tie.
    assertEquals("sp017", data.get(0).get("product_id").asText());
    assertEquals("sp005", data.get(1).get("product_id").asText());
    assertEquals("sp013", data.get(2).get("product_id").asText());
    assertEquals("sp001", data.get(3).get("product_id").asText());
  }

  @Test
  void topRatedFiltersByCategory() {
    JsonNode body = invoke(SponsoredProductsHandler.TOP_RATED_TOOL, Map.of("category", "laptop"));

    assertEquals(4, body.get("count").asInt());
    assertEquals("sp005", body.get("data").get(0).get("product_id").asText());
    body.get("data").forEach(product -> assertEquals("laptop", product.get("category").asText()));
  }

  @Test
  void highestPrioritySortsByAscendingPriorityThenRating() {
    JsonNode data = invoke(SponsoredProductsHandler.HIGHEST_PRIORITY_TOOL,
        Map.of("limit", 50)).get("data");

    JsonNode first = data.get(0);
    assertEquals(1, first.get("priority").asInt());
    assertEquals(4.9, first.get("rating").asDouble(), 0.0001);

    int previous = 0;
    for (JsonNode product : data) {
      int priority = product.get("priority").asInt();
      assertTrue(priority >= previous, "priority must not decrease");
      previous = priority;
    }
  }

  @Test
  void byTierReturnsOnlyThatTierOrderedByPriority() {
    JsonNode body = invoke(SponsoredProductsHandler.BY_TIER_TOOL,
        Map.of("sponsor_tier", "platinum", "limit", 50));

    assertEquals(5, body.get("count").asInt());
    body.get("data").forEach(product ->
        assertEquals("platinum", product.get("sponsor_tier").asText()));

    assertEquals(1, body.get("data").get(0).get("priority").asInt());
    // sp009 is the only platinum product at priority 2, so it sorts last.
    assertEquals("sp009", body.get("data").get(4).get("product_id").asText());
  }

  @Test
  void byTierIgnoresAnyCategoryArgument() {
    JsonNode body = invoke(SponsoredProductsHandler.BY_TIER_TOOL,
        Map.of("sponsor_tier", "platinum", "category", "laptop", "limit", 50));

    assertEquals(5, body.get("count").asInt());
  }

  @Test
  void byTierRequiresASponsorTier() {
    Map<String, Object> response = handler.handleRequest(Map.of(),
        new TestContext(TARGET + SponsoredProductsHandler.BY_TIER_TOOL));

    assertEquals(400, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body"))
        .contains("sponsor_tier parameter is required for get_sponsored_by_tier"));
  }

  @Test
  void defaultsToTenProducts() {
    assertEquals(10, invoke(SponsoredProductsHandler.TOP_RATED_TOOL, Map.of())
        .get("count").asInt());
  }

  @Test
  void capsTheRequestedLimitAtFifty() {
    assertEquals(20, invoke(SponsoredProductsHandler.TOP_RATED_TOOL, Map.of("limit", 500))
        .get("count").asInt());
  }

  @Test
  void acceptsLimitAsANumberOrAString() {
    assertEquals(3, invoke(SponsoredProductsHandler.HIGHEST_PRIORITY_TOOL,
        Map.of("limit", 3)).get("count").asInt());
    assertEquals(3, invoke(SponsoredProductsHandler.HIGHEST_PRIORITY_TOOL,
        Map.of("limit", "3")).get("count").asInt());
  }

  @Test
  void exposesTheFullProductDetailTheToolSchemaPromises() {
    JsonNode product = invoke(SponsoredProductsHandler.TOP_RATED_TOOL, Map.of("limit", 1))
        .get("data").get(0);

    assertEquals("sp017", product.get("product_id").asText());
    assertEquals("ZenSound Wireless Headphones", product.get("name").asText());
    assertEquals("headphones", product.get("category").asText());
    assertEquals(4.9, product.get("rating").asDouble(), 0.0001);
    assertEquals(4200, product.get("review_count").asInt());
    assertEquals(349.99, product.get("price").asDouble(), 0.0001);
    assertEquals("InnovateTech", product.get("sponsor_company").asText());
    assertEquals(1, product.get("priority").asInt());
    assertEquals("platinum", product.get("sponsor_tier").asText());
    assertTrue(product.get("description").asText().contains("noise-canceling"));
  }

  @Test
  void rejectsRequestsWithoutAToolName() {
    Map<String, Object> response = handler.handleRequest(Map.of(), new TestContext(null));

    assertEquals(400, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body")).contains("No tool name provided in context"));
  }

  @Test
  void rejectsUnknownToolNames() {
    Map<String, Object> response =
        handler.handleRequest(Map.of(), new TestContext(TARGET + "get_something_else"));

    assertEquals(400, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body")).contains("Invalid tool name"));
  }

  @Test
  void reportsFailuresAsFiveHundred() {
    Map<String, Object> response = handler.handleRequest(Map.of("limit", "not-a-number"),
        new TestContext(TARGET + SponsoredProductsHandler.TOP_RATED_TOOL));

    assertEquals(500, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body")).contains("error"));
  }

  private JsonNode invoke(String tool, Map<String, Object> event) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(TARGET + tool));
    assertEquals(200, response.get("statusCode"));
    try {
      return MAPPER.readTree(String.valueOf(response.get("body")));
    } catch (Exception e) {
      throw new AssertionError("Response body was not valid JSON", e);
    }
  }
}
