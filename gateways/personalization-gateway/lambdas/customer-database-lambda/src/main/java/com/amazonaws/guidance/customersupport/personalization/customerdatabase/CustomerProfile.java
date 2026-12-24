package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

/** Demographic and preference record held for one customer. */
public record CustomerProfile(
    String customerId,
    int age,
    String gender,
    String income,
    String location,
    String maritalStatus,
    String preferredCategory,
    String priceRange,
    String preferredBrand,
    String loyaltyTier) {
}
