package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import java.util.List;
import java.util.Locale;

/**
 * Renders retrieved chunks as the plain text summaries the Troubleshooting Agent reads. The
 * {@code query_knowledge_base} tool returns its results structured instead, so only the guided
 * tools render through here.
 */
final class TroubleshootingReport {

  private TroubleshootingReport() {
  }

  /** Renders the {@code search_troubleshooting} answer, scores included as confidence. */
  static String troubleshootingGuide(
      String productName, String issueType, List<KnowledgeBaseResult> results) {
    if (results.isEmpty()) {
      return "No troubleshooting information found for " + productName + " " + issueType
          + " issues.";
    }

    StringBuilder report = new StringBuilder()
        .append("Troubleshooting Guide for ").append(titleCase(productName))
        .append(" - ").append(titleCase(issueType)).append(" Issues:\n\n");

    for (int i = 0; i < results.size(); i++) {
      KnowledgeBaseResult result = results.get(i);
      report.append("Solution ").append(i + 1).append(" (Confidence: ")
          .append(String.format(Locale.ROOT, "%.2f", result.score())).append("):\n")
          .append(result.content()).append("\n\n");
    }

    return report.toString().strip();
  }

  /** Renders the {@code get_faq} answer; scores are noise to a customer reading FAQ entries. */
  static String faq(String productName, List<KnowledgeBaseResult> results) {
    if (results.isEmpty()) {
      return "No FAQ information found for " + productName + ".";
    }

    StringBuilder report = new StringBuilder()
        .append("Frequently Asked Questions for ").append(titleCase(productName)).append(":\n\n");

    for (int i = 0; i < results.size(); i++) {
      report.append("FAQ ").append(i + 1).append(":\n")
          .append(results.get(i).content()).append("\n\n");
    }

    return report.toString().strip();
  }

  /**
   * Capitalizes the first letter of every word and lower-cases the rest, so that headings read
   * the same however the agent happened to phrase the argument.
   */
  private static String titleCase(String text) {
    StringBuilder titled = new StringBuilder(text.length());
    boolean startOfWord = true;
    for (char character : text.toCharArray()) {
      titled.append(startOfWord
          ? Character.toUpperCase(character)
          : Character.toLowerCase(character));
      startOfWord = !Character.isLetter(character);
    }
    return titled.toString();
  }
}
