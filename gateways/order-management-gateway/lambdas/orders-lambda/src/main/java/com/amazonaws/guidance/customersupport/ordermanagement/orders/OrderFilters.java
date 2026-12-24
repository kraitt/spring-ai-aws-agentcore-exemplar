package com.amazonaws.guidance.customersupport.ordermanagement.orders;

import java.util.Map;

/**
 * Filters accepted by the {@code get_orders} tool.
 *
 * <p>Tool arguments arrive snake_case, as declared in the tool schema. The camelCase aliases
 * are kept for callers that still invoke this function with API Gateway style query strings.
 *
 * @param returnStatus matched against the order's {@code return_exchange_status}
 * @param limit maximum rows to return; negative means unlimited
 */
public record OrderFilters(
    String customerId,
    String orderId,
    String orderStatus,
    String shippingStatus,
    String returnStatus,
    int limit) {

  public static OrderFilters fromParameters(Map<String, Object> params) {
    return new OrderFilters(
        string(params, "customer_id", "customerId"),
        string(params, "order_id", "orderId"),
        string(params, "order_status", "orderStatus"),
        string(params, "shipping_status", "shippingStatus"),
        string(params, "return_status", "returnStatus"),
        integer(params, "limit", "limit"));
  }

  private static String string(Map<String, Object> params, String key, String alias) {
    Object value = value(params, key, alias);
    if (value == null) {
      return null;
    }
    String text = value.toString().trim();
    return text.isEmpty() ? null : text;
  }

  private static int integer(Map<String, Object> params, String key, String alias) {
    Object value = value(params, key, alias);
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value == null || value.toString().isBlank()) {
      return OrderRepository.DEFAULT_LIMIT;
    }
    return Integer.parseInt(value.toString().trim());
  }

  private static Object value(Map<String, Object> params, String key, String alias) {
    Object value = params.get(key);
    return value != null ? value : params.get(alias);
  }
}
