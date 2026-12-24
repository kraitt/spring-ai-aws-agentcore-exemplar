package com.amazonaws.guidance.customersupport.ordermanagement.orders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrdersHandlerTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final OrdersHandler handler = new OrdersHandler();

  @Test
  void returnsEveryOrderWhenNoFiltersAreSupplied() {
    JsonNode body = invoke(Map.of(), null);

    assertEquals(10, body.get("count").asInt());
    assertEquals("o001", body.get("data").get(0).get("order_id").asText());
  }

  @Test
  void filtersByCustomer() {
    JsonNode body = invoke(Map.of("customer_id", "cust001"), null);

    assertEquals(3, body.get("count").asInt());
    body.get("data").forEach(order ->
        assertEquals("cust001", order.get("customer_id").asText()));
  }

  @Test
  void filtersByOrderId() {
    JsonNode body = invoke(Map.of("order_id", "o003"), null);

    assertEquals(1, body.get("count").asInt());
    JsonNode order = body.get("data").get(0);
    assertEquals("promax laptop", order.get("product_name").asText());
    assertEquals("returned", order.get("return_exchange_status").asText());
  }

  @Test
  void filtersByOrderAndShippingStatus() {
    JsonNode body = invoke(Map.of("order_status", "shipped", "shipping_status", "in transit"), null);

    assertEquals(2, body.get("count").asInt());
    body.get("data").forEach(order -> {
      assertEquals("shipped", order.get("order_status").asText());
      assertEquals("in transit", order.get("shipping_status").asText());
    });
  }

  @Test
  void returnStatusMatchesTheReturnExchangeColumn() {
    JsonNode body = invoke(Map.of("return_status", "returned"), null);

    assertEquals(2, body.get("count").asInt());
    body.get("data").forEach(order ->
        assertEquals("returned", order.get("return_exchange_status").asText()));
  }

  @Test
  void appliesTheRequestedLimit() {
    assertEquals(3, invoke(Map.of("limit", 3), null).get("count").asInt());
    assertEquals(3, invoke(Map.of("limit", "3"), null).get("count").asInt());
  }

  @Test
  void summaryToolGroupsByStatusMostPopulatedFirst() {
    JsonNode body = invoke(Map.of(), "orders___get_orders_summary");

    assertEquals(4, body.get("count").asInt());
    JsonNode first = body.get("data").get(0);
    assertEquals("delivered", first.get("order_status").asText());
    assertEquals(5, first.get("total_orders").asInt());
  }

  @Test
  void summaryIsAlsoReachableByPath() {
    JsonNode body = invoke(Map.of("path", "/orders/summary"), null);

    assertEquals(4, body.get("count").asInt());
    assertEquals("delivered", body.get("data").get(0).get("order_status").asText());
  }

  @Test
  void supportsLegacyQueryStringPayloads() {
    JsonNode body = invoke(Map.of("queryStringParameters",
        Map.of("customerId", "cust001", "orderStatus", "cancelled")), null);

    assertEquals(1, body.get("count").asInt());
    assertEquals("o005", body.get("data").get(0).get("order_id").asText());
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
