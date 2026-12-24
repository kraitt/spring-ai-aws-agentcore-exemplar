package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

import java.util.List;
import java.util.Optional;

/**
 * Sample customer profiles and the queries the gateway tools expose over them.
 *
 * <p>The dataset is static demo data, so it lives in memory rather than in a database.
 */
public final class CustomerRepository {

  /** Number of similar customers {@code get_similar_insights} reports on. */
  public static final int SIMILAR_CUSTOMER_LIMIT = 5;

  private static final List<CustomerProfile> CUSTOMERS_DATA = List.of(
      new CustomerProfile("cust001", 28, "male", "70000-90000", "san francisco", "single",
          "computer", "high", "apple", "gold"),
      new CustomerProfile("cust002", 32, "female", "50000-70000", "new york", "married",
          "watch", "medium", "fitbit", "silver"),
      new CustomerProfile("cust003", 24, "male", "30000-50000", "austin", "single",
          "headphones", "low", "generic", "bronze"),
      new CustomerProfile("cust004", 45, "male", "100000+", "seattle", "married",
          "computer", "high", "microsoft", "platinum"),
      new CustomerProfile("cust005", 20, "female", "20000-30000", "boston", "single",
          "phone", "low", "samsung", "bronze"),
      new CustomerProfile("cust006", 38, "female", "70000-90000", "chicago", "married",
          "speaker", "medium", "sonos", "gold"),
      new CustomerProfile("cust007", 26, "male", "50000-70000", "los angeles", "single",
          "headphones", "medium", "sony", "silver"),
      new CustomerProfile("cust008", 35, "female", "90000-100000", "denver", "married",
          "computer", "high", "dell", "gold"),
      new CustomerProfile("cust009", 29, "male", "40000-60000", "miami", "single",
          "speaker", "medium", "jbl", "silver"),
      new CustomerProfile("cust010", 41, "female", "80000-100000", "portland", "married",
          "watch", "high", "garmin", "platinum"));

  private CustomerRepository() {
  }

  /** Looks a customer up by id, ignoring case as the tool callers are inconsistent about it. */
  public static Optional<CustomerProfile> findById(String customerId) {
    return CUSTOMERS_DATA.stream()
        .filter(customer -> customer.customerId().equalsIgnoreCase(customerId))
        .findFirst();
  }

  /**
   * Returns other customers sharing at least one of the target's preferred category, price
   * range or loyalty tier, in dataset order and capped at {@link #SIMILAR_CUSTOMER_LIMIT}.
   */
  public static List<CustomerProfile> findSimilar(CustomerProfile target) {
    return CUSTOMERS_DATA.stream()
        .filter(customer -> !customer.customerId().equalsIgnoreCase(target.customerId()))
        .filter(customer -> sharesAnyTrait(customer, target))
        .limit(SIMILAR_CUSTOMER_LIMIT)
        .toList();
  }

  private static boolean sharesAnyTrait(CustomerProfile customer, CustomerProfile target) {
    return customer.preferredCategory().equalsIgnoreCase(target.preferredCategory())
        || customer.priceRange().equalsIgnoreCase(target.priceRange())
        || customer.loyaltyTier().equalsIgnoreCase(target.loyaltyTier());
  }
}
