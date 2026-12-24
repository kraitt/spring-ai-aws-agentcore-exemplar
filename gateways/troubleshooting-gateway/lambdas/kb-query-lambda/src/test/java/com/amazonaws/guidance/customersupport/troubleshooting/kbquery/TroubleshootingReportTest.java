package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TroubleshootingReportTest {

  private static final List<KnowledgeBaseResult> RESULTS = List.of(
      new KnowledgeBaseResult("Re-pair the device from Bluetooth settings.", 0.8421, Map.of()),
      new KnowledgeBaseResult("Reset the headphones by holding power for 10s.", 0.5, Map.of()));

  @Test
  void numbersSolutionsAndShowsTheirConfidence() {
    assertEquals("""
        Troubleshooting Guide for Headphones - Bluetooth Issues:

        Solution 1 (Confidence: 0.84):
        Re-pair the device from Bluetooth settings.

        Solution 2 (Confidence: 0.50):
        Reset the headphones by holding power for 10s.""",
        TroubleshootingReport.troubleshootingGuide("headphones", "bluetooth", RESULTS));
  }

  @Test
  void titleCasesEveryWordOfTheHeading() {
    assertEquals("Troubleshooting Guide for Wireless Headphones - Battery Drain Issues:",
        TroubleshootingReport
            .troubleshootingGuide("wireless HEADPHONES", "battery drain", RESULTS)
            .lines()
            .findFirst()
            .orElseThrow());
  }

  @Test
  void namesTheProductAndIssueWhenNothingWasRetrieved() {
    assertEquals("No troubleshooting information found for headphones bluetooth issues.",
        TroubleshootingReport.troubleshootingGuide("headphones", "bluetooth", List.of()));
  }

  @Test
  void numbersFaqEntriesWithoutScores() {
    assertEquals("""
        Frequently Asked Questions for Headphones:

        FAQ 1:
        Re-pair the device from Bluetooth settings.

        FAQ 2:
        Reset the headphones by holding power for 10s.""",
        TroubleshootingReport.faq("headphones", RESULTS));
  }

  @Test
  void namesTheProductWhenNoFaqWasRetrieved() {
    assertEquals("No FAQ information found for headphones.",
        TroubleshootingReport.faq("headphones", List.of()));
  }
}
