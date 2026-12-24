package com.amazonaws.guidance.customersupport.ordermanagement.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryHandlerTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final InventoryHandler handler = new InventoryHandler();

  @Test
  void returnsEveryItemWhenNoFiltersAreSupplied() {
    JsonNode body = invoke(Map.of(), null);

    assertEquals(15, body.get("count").asInt());
    assertEquals("p001", body.get("data").get(0).get("product_id").asText());
  }

  @Test
  void filtersByCategoryAndStockStatus() {
    JsonNode body = invoke(Map.of("category", "computer", "in_stock", true), null);

    assertEquals(2, body.get("count").asInt());
    body.get("data").forEach(item -> {
      assertEquals("computer", item.get("category").asText());
      assertEquals("yes", item.get("in_stock").asText());
    });
  }

  @Test
  void matchesProductNamePartially() {
    JsonNode body = invoke(Map.of("product_name", "laptop"), null);

    assertEquals(4, body.get("count").asInt());
    body.get("data").forEach(item ->
        assertTrue(item.get("product_name").asText().contains("laptop")));
  }

  @Test
  void lowStockReturnsItemsAtOrBelowTheReorderThreshold() {
    JsonNode body = invoke(Map.of("low_stock", true), null);

    assertEquals(2, body.get("count").asInt());
    body.get("data").forEach(item ->
        assertTrue(item.get("quantity").asInt() <= item.get("reorder_threshold").asInt()));
  }

  @Test
  void appliesTheRequestedLimit() {
    assertEquals(3, invoke(Map.of("limit", 3), null).get("count").asInt());
    assertEquals(3, invoke(Map.of("limit", "3"), null).get("count").asInt());
  }

  @Test
  void summaryToolGroupsByCategoryMostPopulatedFirst() {
    JsonNode body = invoke(Map.of(), "inventory___get_inventory_summary");

    assertEquals(5, body.get("count").asInt());
    JsonNode first = body.get("data").get(0);
    assertEquals("computer", first.get("category").asText());
    assertEquals(4, first.get("total_items").asInt());
    assertEquals(2, first.get("in_stock_items").asInt());
  }

  @Test
  void supportsLegacyQueryStringPayloads() {
    JsonNode body = invoke(Map.of("queryStringParameters",
        Map.of("productId", "p001", "inStock", "true")), null);

    assertEquals(1, body.get("count").asInt());
    assertEquals("p001", body.get("data").get(0).get("product_id").asText());
  }

  @Test
  void reportsFailuresAsFiveHundred() {
    Map<String, Object> response =
        handler.handleRequest(Map.of("limit", "not-a-number"), new TestContext(null));

    assertEquals(500, response.get("statusCode"));
    assertTrue(String.valueOf(response.get("body")).contains("error"));
  }

  private JsonNode invoke(Map<String, Object> event, String toolName) {
    Map<String, Object> response = handler.handleRequest(event, new TestContext(toolName));
    assertEquals(200, response.get("statusCode"));
    try {
      return MAPPER.readTree(String.valueOf(response.get("body")));
    } catch (Exception e) {
      throw new AssertionError("Response body was not valid JSON", e);
    }
  }
}
