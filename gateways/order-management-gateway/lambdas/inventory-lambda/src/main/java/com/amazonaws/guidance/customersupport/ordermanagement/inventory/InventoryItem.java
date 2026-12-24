package com.amazonaws.guidance.customersupport.ordermanagement.inventory;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A single inventory row. Property names are the snake_case keys the tool schema
 * (gateways/order-management-gateway/lambdas/inventory-lambda/src/mainschemas/inventory-tools.json) documents to the model.
 */
public record InventoryItem(
    @JsonProperty("product_id") String productId,
    @JsonProperty("product_name") String productName,
    @JsonProperty("category") String category,
    @JsonProperty("quantity") int quantity,
    @JsonProperty("in_stock") String inStock,
    @JsonProperty("reorder_threshold") int reorderThreshold,
    @JsonProperty("reorder_quantity") int reorderQuantity,
    @JsonProperty("last_restock_date") String lastRestockDate) {

  public boolean isLowStock() {
    return quantity <= reorderThreshold;
  }
}
