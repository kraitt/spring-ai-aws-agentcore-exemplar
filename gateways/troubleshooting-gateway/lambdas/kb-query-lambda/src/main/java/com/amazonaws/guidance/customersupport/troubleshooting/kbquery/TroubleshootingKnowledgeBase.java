package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import java.util.List;

/**
 * Source of product documentation, troubleshooting guides and FAQs, backed by a Bedrock Knowledge
 * Base in production.
 */
@FunctionalInterface
public interface TroubleshootingKnowledgeBase {

  /**
   * Returns the chunks most relevant to a query, most relevant first.
   *
   * @param query the search text
   * @param maxResults maximum number of chunks to return
   * @throws RuntimeException if the knowledge base cannot be queried
   */
  List<KnowledgeBaseResult> query(String query, int maxResults);
}
