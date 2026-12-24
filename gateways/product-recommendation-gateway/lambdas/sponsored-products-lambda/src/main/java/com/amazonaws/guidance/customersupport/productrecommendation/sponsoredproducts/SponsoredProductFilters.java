package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import java.util.Map;

/**
 * Filters accepted by the sponsored product tools. {@code category} applies to the two catalogue
 * wide tools, {@code sponsorTier} only to {@code get_sponsored_by_tier}.
 *
 * <p>Tool arguments arrive snake_case, as declared in the tool schema.
 *
 * @param limit maximum rows to return, capped at {@link SponsoredProductRepository#MAX_LIMIT};
 *     negative means unlimited
 */
public record SponsoredProductFilters(String category, String sponsorTier, int limit) {

  public static SponsoredProductFilters fromParameters(Map<String, Object> params) {
    return new SponsoredProductFilters(
        string(params, "category"),
        string(params, "sponsor_tier"),
        Math.min(limit(params), SponsoredProductRepository.MAX_LIMIT));
  }

  private static String string(Map<String, Object> params, String key) {
    Object value = params.get(key);
    if (value == null) {
      return null;
    }
    String text = value.toString().trim();
    return text.isEmpty() ? null : text;
  }

  private static int limit(Map<String, Object> params) {
    Object value = params.get("limit");
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value == null || value.toString().isBlank()) {
      return SponsoredProductRepository.DEFAULT_LIMIT;
    }
    return Integer.parseInt(value.toString().trim());
  }
}
