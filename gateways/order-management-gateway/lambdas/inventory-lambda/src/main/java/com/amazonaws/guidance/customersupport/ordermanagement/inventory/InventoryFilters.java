package com.amazonaws.guidance.customersupport.ordermanagement.inventory;

import java.util.Map;

/**
 * Filters accepted by the {@code get_inventory} tool.
 *
 * <p>Tool arguments arrive snake_case, as declared in the tool schema. The camelCase aliases
 * are kept for callers that still invoke this function with API Gateway style query strings.
 *
 * @param limit maximum rows to return; negative means unlimited
 */
public record InventoryFilters(
    String productId,
    String productName,
    String category,
    Boolean inStock,
    Boolean lowStock,
    int limit) {

  public static InventoryFilters fromParameters(Map<String, Object> params) {
    return new InventoryFilters(
        string(params, "product_id", "productId"),
        string(params, "product_name", "productName"),
        string(params, "category", "category"),
        bool(params, "in_stock", "inStock"),
        bool(params, "low_stock", "lowStock"),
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

  private static Boolean bool(Map<String, Object> params, String key, String alias) {
    Object value = value(params, key, alias);
    if (value instanceof Boolean booleanValue) {
      return booleanValue;
    }
    if (value == null) {
      return null;
    }
    return Boolean.parseBoolean(value.toString().trim());
  }

  private static int integer(Map<String, Object> params, String key, String alias) {
    Object value = value(params, key, alias);
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value == null || value.toString().isBlank()) {
      return InventoryRepository.DEFAULT_LIMIT;
    }
    return Integer.parseInt(value.toString().trim());
  }

  private static Object value(Map<String, Object> params, String key, String alias) {
    Object value = params.get(key);
    return value != null ? value : params.get(alias);
  }
}
