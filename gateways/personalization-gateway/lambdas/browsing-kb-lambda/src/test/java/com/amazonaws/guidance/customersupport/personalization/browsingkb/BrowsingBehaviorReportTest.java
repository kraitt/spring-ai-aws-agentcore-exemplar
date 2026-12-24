package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrowsingBehaviorReportTest {

  @Test
  void truncatesChunksLongerThanTwoHundredCharacters() {
    String chunk = "x".repeat(250);

    String report = BrowsingBehaviorReport.render("cust007", List.of(new BrowsingSession(chunk, 1)));

    assertTrue(report.contains("1. " + "x".repeat(200) + "...\n"));
    assertTrue(report.endsWith("Relevance Score: 1.000"));
  }

  @Test
  void leavesShorterChunksIntact() {
    String chunk = "x".repeat(200);

    assertTrue(BrowsingBehaviorReport.render("cust007", List.of(new BrowsingSession(chunk, 1)))
        .contains("1. " + chunk + "\n"));
  }

  @Test
  void namesTheCustomerWhenNothingWasRetrieved() {
    assertEquals("No browsing behavior found for customer cust007",
        BrowsingBehaviorReport.render("cust007", List.of()));
  }
}
