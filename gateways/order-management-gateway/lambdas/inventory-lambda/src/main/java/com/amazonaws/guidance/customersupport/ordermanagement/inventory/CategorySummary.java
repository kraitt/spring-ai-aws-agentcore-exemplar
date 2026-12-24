package com.amazonaws.guidance.customersupport.ordermanagement.inventory;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One row of the inventory summary, grouped by product category. */
public record CategorySummary(
    @JsonProperty("category") String category,
    @JsonProperty("total_items") long totalItems,
    @JsonProperty("in_stock_items") long inStockItems) {
}
