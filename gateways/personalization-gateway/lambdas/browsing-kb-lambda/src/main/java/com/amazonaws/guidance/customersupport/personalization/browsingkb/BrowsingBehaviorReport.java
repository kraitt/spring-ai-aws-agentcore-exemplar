package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import java.util.List;
import java.util.Locale;

/**
 * Renders retrieved sessions as the plain text summary the Personalization Agent reads. Chunks
 * are truncated so that a handful of sessions stay within a useful share of the agent's context.
 */
final class BrowsingBehaviorReport {

  private static final int MAX_CHUNK_LENGTH = 200;

  private BrowsingBehaviorReport() {
  }

  static String render(String customerId, List<BrowsingSession> sessions) {
    if (sessions.isEmpty()) {
      return "No browsing behavior found for customer " + customerId;
    }

    StringBuilder report = new StringBuilder()
        .append("Browsing Behavior for ").append(customerId)
        .append(" (last ").append(sessions.size()).append(" sessions):\n");

    for (int i = 0; i < sessions.size(); i++) {
      BrowsingSession session = sessions.get(i);
      report.append(i + 1).append(". ").append(truncate(session.text())).append('\n')
          .append("   Relevance Score: ")
          .append(String.format(Locale.ROOT, "%.3f", session.score()))
          .append("\n\n");
    }

    return report.toString().strip();
  }

  private static String truncate(String text) {
    return text.length() > MAX_CHUNK_LENGTH
        ? text.substring(0, MAX_CHUNK_LENGTH) + "..."
        : text;
  }
}
