package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders similar customers as plain text, spelling out which traits each one shares with the
 * target so the agent can explain its cross-sell suggestions rather than assert them.
 */
final class SimilarCustomerReport {

  private SimilarCustomerReport() {
  }

  static String render(String customerId, CustomerProfile target, List<CustomerProfile> similar) {
    if (similar.isEmpty()) {
      return "No similar customers found for " + customerId;
    }

    StringBuilder insights = new StringBuilder()
        .append("Similar Customer Insights for ").append(customerId).append(":\n\n");

    for (int i = 0; i < similar.size(); i++) {
      CustomerProfile customer = similar.get(i);
      insights.append(i + 1).append(". Customer ").append(customer.customerId()).append(":\n")
          .append("   - Preferred Category: ").append(customer.preferredCategory()).append('\n')
          .append("   - Price Range: ").append(customer.priceRange()).append('\n')
          .append("   - Preferred Brand: ").append(customer.preferredBrand()).append('\n')
          .append("   - Loyalty Tier: ").append(customer.loyaltyTier()).append('\n')
          .append("   - Similarity: ").append(String.join(", ", sharedTraits(customer, target)))
          .append('\n')
          .append("   - Insight: Similar customer prefers ").append(customer.preferredBrand())
          .append(" brand in ").append(customer.preferredCategory()).append(" category\n\n");
    }

    return insights.toString().strip();
  }

  /** Describes each trait in terms of the target's values, as the agent reasons about them. */
  private static List<String> sharedTraits(CustomerProfile customer, CustomerProfile target) {
    List<String> traits = new ArrayList<>();
    if (customer.preferredCategory().equalsIgnoreCase(target.preferredCategory())) {
      traits.add("shared preference for " + target.preferredCategory());
    }
    if (customer.priceRange().equalsIgnoreCase(target.priceRange())) {
      traits.add("similar price range (" + target.priceRange() + ")");
    }
    if (customer.loyaltyTier().equalsIgnoreCase(target.loyaltyTier())) {
      traits.add("same loyalty tier (" + target.loyaltyTier() + ")");
    }
    return traits;
  }
}
