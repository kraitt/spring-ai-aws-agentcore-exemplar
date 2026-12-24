package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import java.util.List;

/** Source of a customer's browsing sessions, backed by a Bedrock Knowledge Base in production. */
@FunctionalInterface
public interface BrowsingKnowledgeBase {

  /**
   * Returns the most relevant browsing sessions for a customer, most relevant first.
   *
   * @param customerId the customer whose sessions to retrieve
   * @param limit maximum number of sessions to return
   */
  List<BrowsingSession> sessions(String customerId, int limit);
}
