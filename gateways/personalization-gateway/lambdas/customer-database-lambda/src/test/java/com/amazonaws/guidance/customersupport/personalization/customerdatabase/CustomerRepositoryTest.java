package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomerRepositoryTest {

  @Test
  void findsCustomersRegardlessOfTheCaseUsed() {
    assertEquals("cust001", CustomerRepository.findById("CuSt001").orElseThrow().customerId());
    assertTrue(CustomerRepository.findById("cust404").isEmpty());
  }

  @Test
  void matchesOnAnySharedTraitButNeverOnTheCustomerThemselves() {
    CustomerProfile target = CustomerRepository.findById("cust001").orElseThrow();

    List<CustomerProfile> similar = CustomerRepository.findSimilar(target);

    assertFalse(similar.contains(target));
    similar.forEach(customer -> assertTrue(
        customer.preferredCategory().equals(target.preferredCategory())
            || customer.priceRange().equals(target.priceRange())
            || customer.loyaltyTier().equals(target.loyaltyTier()),
        customer.customerId() + " shares no trait with the target"));
  }

  @Test
  void reportsSimilarCustomersInDatasetOrder() {
    // cust006 is the densest match in the sample data, at exactly the reported limit
    CustomerProfile target = CustomerRepository.findById("cust006").orElseThrow();

    assertEquals(List.of("cust001", "cust002", "cust007", "cust008", "cust009"),
        CustomerRepository.findSimilar(target).stream().map(CustomerProfile::customerId).toList());
  }

  @Test
  void neverReportsMoreThanTheLimitForAnyCustomer() {
    for (int i = 1; i <= 10; i++) {
      CustomerProfile target =
          CustomerRepository.findById("cust%03d".formatted(i)).orElseThrow();

      assertTrue(
          CustomerRepository.findSimilar(target).size()
              <= CustomerRepository.SIMILAR_CUSTOMER_LIMIT,
          target.customerId() + " reported more similar customers than the limit");
    }
  }
}
