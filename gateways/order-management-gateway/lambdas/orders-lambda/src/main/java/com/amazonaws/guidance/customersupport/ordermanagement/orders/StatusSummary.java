package com.amazonaws.guidance.customersupport.ordermanagement.orders;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One row of the orders summary, grouped by order status. */
public record StatusSummary(
    @JsonProperty("order_status") String orderStatus,
    @JsonProperty("total_orders") long totalOrders) {
}
