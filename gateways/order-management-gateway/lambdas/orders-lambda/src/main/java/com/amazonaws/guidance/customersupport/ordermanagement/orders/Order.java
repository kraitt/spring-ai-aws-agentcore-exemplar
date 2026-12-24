package com.amazonaws.guidance.customersupport.ordermanagement.orders;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A single order row. Property names are the snake_case keys the tool schema
 * (gateways/order-management-gateway/lambdas/orders-lambda/src/main/resources/schemas/orders-tools.json) documents to the model.
 */
public record Order(
    @JsonProperty("order_id") String orderId,
    @JsonProperty("customer_id") String customerId,
    @JsonProperty("product_id") String productId,
    @JsonProperty("product_name") String productName,
    @JsonProperty("order_status") String orderStatus,
    @JsonProperty("shipping_status") String shippingStatus,
    @JsonProperty("return_exchange_status") String returnExchangeStatus,
    @JsonProperty("order_date") String orderDate,
    @JsonProperty("delivery_date") String deliveryDate) {
}
