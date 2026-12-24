package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

/** Renders a customer profile as the plain text summary the Personalization Agent reads. */
final class CustomerProfileReport {

  private CustomerProfileReport() {
  }

  static String render(CustomerProfile customer) {
    return """
        Customer Profile for %s:
        Age: %d
        Gender: %s
        Income: %s
        Location: %s
        Marital Status: %s
        Preferred Category: %s
        Price Range: %s
        Preferred Brand: %s
        Loyalty Tier: %s""".formatted(
        customer.customerId(),
        customer.age(),
        customer.gender(),
        customer.income(),
        customer.location(),
        customer.maritalStatus(),
        customer.preferredCategory(),
        customer.priceRange(),
        customer.preferredBrand(),
        customer.loyaltyTier());
  }
}
