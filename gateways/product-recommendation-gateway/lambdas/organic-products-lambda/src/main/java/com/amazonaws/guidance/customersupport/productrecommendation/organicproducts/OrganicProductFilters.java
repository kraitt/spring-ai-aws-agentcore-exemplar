package com.amazonaws.guidance.customersupport.productrecommendation.organicproducts;

import java.util.Map;

/**
 * Filters shared by all three organic product tools.
 *
 * <p>Tool arguments arrive snake_case, as declared in the tool schema.
 *
 * @param limit maximum rows to return, capped at {@link OrganicProductRepository#MAX_LIMIT};
 *     negative means unlimited
 */
public record OrganicProductFilters(String category, int limit, boolean includeOutOfStock) {

  public static OrganicProductFilters fromParameters(Map<String, Object> params) {
    return new OrganicProductFilters(
        category(params),
        Math.min(limit(params), OrganicProductRepository.MAX_LIMIT),
        includeOutOfStock(params));
  }

  private static String category(Map<String, Object> params) {
    Object value = params.get("category");
    if (value == null) {
      return null;
    }
    String category = value.toString().trim();
    return category.isEmpty() ? null : category;
  }

  private static int limit(Map<String, Object> params) {
    Object value = params.get("limit");
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value == null || value.toString().isBlank()) {
      return OrganicProductRepository.DEFAULT_LIMIT;
    }
    return Integer.parseInt(value.toString().trim());
  }

  private static boolean includeOutOfStock(Map<String, Object> params) {
    Object value = params.get("include_out_of_stock");
    if (value instanceof Boolean booleanValue) {
      return booleanValue;
    }
    return value != null && Boolean.parseBoolean(value.toString().trim());
  }
}
