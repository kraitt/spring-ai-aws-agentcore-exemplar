package com.amazonaws.guidance.customersupport.productrecommendation.organicproducts;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A single organic catalogue row. Property names are the snake_case keys the tool schema
 * (gateway/schemas/organic-products-tools.json) documents to the model.
 */
public record OrganicProduct(
    @JsonProperty("product_id") String productId,
    @JsonProperty("name") String name,
    @JsonProperty("description") String description,
    @JsonProperty("category") String category,
    @JsonProperty("rating") double rating,
    @JsonProperty("review_count") int reviewCount,
    @JsonProperty("price") double price,
    @JsonProperty("units_sold") int unitsSold,
    @JsonProperty("stock_quantity") int stockQuantity,
    @JsonProperty("in_stock") String inStock,
    @JsonProperty("popularity_score") double popularityScore) {

  /**
   * Builds a product with its popularity score derived rather than hand-written, using the
   * catalogue's long-standing weighting:
   * {@code rating * 0.3 + ln(reviewCount + 1) * 0.3 + ln(unitsSold + 1) * 0.4}.
   */
  static OrganicProduct of(
      String productId,
      String name,
      String description,
      String category,
      double rating,
      int reviewCount,
      double price,
      int unitsSold,
      int stockQuantity,
      String inStock) {
    return new OrganicProduct(productId, name, description, category, rating, reviewCount, price,
        unitsSold, stockQuantity, inStock, popularityScore(rating, reviewCount, unitsSold));
  }

  private static double popularityScore(double rating, int reviewCount, int unitsSold) {
    return (rating * 0.3)
        + (Math.log(reviewCount + 1.0) * 0.3)
        + (Math.log(unitsSold + 1.0) * 0.4);
  }

  public boolean isInStock() {
    return "yes".equals(inStock);
  }
}
