package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A single sponsored catalogue row. Property names are the snake_case keys the tool schema
 * (gateways/product-recommendation-gateway/lambdas/sponsored-products-lambda/src/main/resources/schemas/sponsored-products-tools.json) documents to the model.
 *
 * @param priority placement rank paid for by the sponsor; lower wins
 */
public record SponsoredProduct(
    @JsonProperty("product_id") String productId,
    @JsonProperty("name") String name,
    @JsonProperty("description") String description,
    @JsonProperty("category") String category,
    @JsonProperty("rating") double rating,
    @JsonProperty("review_count") int reviewCount,
    @JsonProperty("price") double price,
    @JsonProperty("sponsor_company") String sponsorCompany,
    @JsonProperty("priority") int priority,
    @JsonProperty("sponsor_tier") String sponsorTier) {
}
