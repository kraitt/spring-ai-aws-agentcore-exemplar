package com.amazonaws.guidance.customersupport.productrecommendation.organicproducts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrganicProductsHandlerTest {

  private static final String TARGET = "organic-products___";
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final OrganicProductsHandler handler = new OrganicProductsHandler();

  @Test
  void topRatedSortsByRatingThenReviewCount() {
    JsonNode data = invoke(OrganicProductsHandler.TOP_RATED_TOOL, Map.of("limit", 4)).get("data");

    // op021 and op006 both sit at 4.9, so the review count breaks the tie.
    assertEquals("op021", data.get(0).get("product_id").asText());
    assertEquals("op006", data.get(1).get("product_id").asText());
    assertEquals("op016", data.get(2).get("product_id").asText());
    assertEquals("op001", data.get(3).get("product_id").asText());
  }

  @Test
  void bestSellersSortsByUnitsSold() {
    JsonNode data = invoke(OrganicProductsHandler.BEST_SELLERS_TOOL,
        Map.of("category", "headphones")).get("data");

    assertEquals("op024", data.get(0).get("product_id").asText());
    assertEquals("op023", data.get(1).get("product_id").asText());
    assertEquals("op021", data.get(2).get("product_id").asText());
    assertEquals("op022", data.get(3).get("product_id").asText());
  }

  @Test
  void mostPopularSortsByTheBlendedPopularityScore() {
    JsonNode data = invoke(OrganicProductsHandler.MOST_POPULAR_TOOL, Map.of("limit", 3)).get("data");

    // A different ordering to top_rated, which ranks op006 second on rating alone.
    assertEquals("op021", data.get(0).get("product_id").asText());
    assertEquals("op016", data.get(1).get("product_id").asText());
    assertEquals("op024", data.get(2).get("product_id").asText());
  }

  @Test
  void popularityScoreWeightsRatingReviewsAndSales() {
    JsonNode top = invoke(OrganicProductsHandler.MOST_POPULAR_TOOL, Map.of("limit", 1))
        .get("data").get(0);

    // 4.9 * 0.3 + ln(6201) * 0.3 + ln(28001) * 0.4
    assertEquals(8.1858, top.get("popularity_score").asDouble(), 0.0001);
  }

  @Test
  void excludesOutOfStockProductsByDefault() {
    JsonNode body = invoke(OrganicProductsHandler.TOP_RATED_TOOL, Map.of("limit", 50));

    assertEquals(20, body.get("count").asInt());
    body.get("data").forEach(product -> assertEquals("yes", product.get("in_stock").asText()));
  }

  @Test
  void includesOutOfStockProductsWhenAsked() {
    JsonNode body = invoke(OrganicProductsHandler.TOP_RATED_TOOL,
        Map.of("limit", 50, "include_out_of_stock", true));

    assertEquals(25, body.get("count").asInt());
  }

  @Test
  void filtersByCategory() {
    JsonNode body = invoke(OrganicProductsHandler.TOP_RATED_TOOL, Map.of("category", "laptop"));

    assertEquals(4, body.get("count").asInt());
    body.get("data").forEach(product -> assertEquals("laptop", product.get("category").asText()));
  }

  @Test
  void defaultsToTenProducts() {
    assertEquals(10, invoke(OrganicProductsHandler.MOST_POPULAR_TOOL, Map.of()).get("count").asInt());
  }

  @Test
  void capsTheRequestedLimitAtFifty() {
    JsonNode body = invoke(OrganicProductsHandler.TOP_RATED_TOOL,
        Map.of("limit", 500, "include_out_of_stock", true));

    assertEquals(25, body.get("count").asInt());
  }

  @Test
  void acceptsLimitAsANumberOrAString() {
    assertEquals(3, invoke(OrganicProductsHandler.BEST_SELLERS_TOOL,
        Map.of("limit", 3)).get("count").asInt());
    assertEquals(3, invoke(OrganicProductsHandler.BEST_SELLERS_TOOL,
        Map.of("limit", "3")).get("count").asInt());
  }

  @Test
  void exposesTheFullProductDetailTheToolSchemaPromises() {
    JsonNode product = invoke(OrganicProductsHandler.TOP_RATED_TOOL, Map.of("limit", 1))
        .get("data").get(0);

    assertEquals("op021", product.get("product_id").asText());
    assertEquals("ZenSound Wireless Headphones", product.get("name").asText());
    assertEquals("headphones", product.get("category").asText());
    assertEquals(4.9, product.get("rating").asDouble(), 0.0001);
    assertEquals(6200, product.get("review_count").asInt());
    assertEquals(349.99, product.get("price").asDouble(), 0.0001);
    assertEquals(28000, product.get("units_sold").asInt());
    assertEquals(150, product.get("stock_quantity").asInt());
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
        new TestContext(TARGET + OrganicProductsHandler.TOP_RATED_TOOL));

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
