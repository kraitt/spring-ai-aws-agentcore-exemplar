package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.bedrockagentruntime.BedrockAgentRuntimeClient;
import software.amazon.awssdk.services.bedrockagentruntime.model.FilterAttribute;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseQuery;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseRetrievalConfiguration;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseRetrievalResult;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseVectorSearchConfiguration;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrievalFilter;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrieveRequest;

import java.util.List;
import java.util.Locale;

/**
 * Retrieves browsing sessions from a Bedrock Knowledge Base, scoped to a single customer by a
 * {@code customer_id} metadata filter so one customer can never see another's history.
 */
public final class BedrockBrowsingKnowledgeBase implements BrowsingKnowledgeBase {

  static final String KNOWLEDGE_BASE_ID_VARIABLE = "KNOWLEDGE_BASE_ID";
  static final String DEFAULT_KNOWLEDGE_BASE_ID = "PersonalizationKB-dev";

  /** Sessions are stored as free text, so the vector search is steered by a fixed query. */
  private static final String RETRIEVAL_QUERY = "browsing session product viewed actions";

  private static final String CUSTOMER_ID_KEY = "customer_id";

  private final BedrockAgentRuntimeClient client;
  private final String knowledgeBaseId;

  BedrockBrowsingKnowledgeBase(BedrockAgentRuntimeClient client, String knowledgeBaseId) {
    this.client = client;
    this.knowledgeBaseId = knowledgeBaseId;
  }

  /** Builds the production instance, reading the knowledge base id from the function environment. */
  public static BedrockBrowsingKnowledgeBase fromEnvironment() {
    String knowledgeBaseId = System.getenv(KNOWLEDGE_BASE_ID_VARIABLE);
    return new BedrockBrowsingKnowledgeBase(
        BedrockAgentRuntimeClient.builder()
            .httpClientBuilder(UrlConnectionHttpClient.builder())
            .build(),
        knowledgeBaseId == null || knowledgeBaseId.isBlank()
            ? DEFAULT_KNOWLEDGE_BASE_ID
            : knowledgeBaseId);
  }

  @Override
  public List<BrowsingSession> sessions(String customerId, int limit) {
    try {
      return client.retrieve(retrieveRequest(customerId, limit)).retrievalResults().stream()
          .map(BedrockBrowsingKnowledgeBase::toSession)
          .toList();
    } catch (RuntimeException e) {
      // A retrieval failure is reported to the agent as "no browsing behavior" rather than as a
      // tool error, so that a degraded Knowledge Base does not fail the whole conversation.
      System.out.println("Knowledge Base query error: " + e);
      return List.of();
    }
  }

  private RetrieveRequest retrieveRequest(String customerId, int limit) {
    return RetrieveRequest.builder()
        .knowledgeBaseId(knowledgeBaseId)
        .retrievalQuery(KnowledgeBaseQuery.builder().text(RETRIEVAL_QUERY).build())
        .retrievalConfiguration(KnowledgeBaseRetrievalConfiguration.builder()
            .vectorSearchConfiguration(KnowledgeBaseVectorSearchConfiguration.builder()
                .numberOfResults(limit)
                // Ingested metadata holds the customer id upper-cased, e.g. CUST007
                .filter(RetrievalFilter.fromEqualsValue(FilterAttribute.builder()
                    .key(CUSTOMER_ID_KEY)
                    .value(Document.fromString(customerId.toUpperCase(Locale.ROOT)))
                    .build()))
                .build())
            .build())
        .build();
  }

  private static BrowsingSession toSession(KnowledgeBaseRetrievalResult result) {
    String text = result.content() == null || result.content().text() == null
        ? "No content available"
        : result.content().text();
    return new BrowsingSession(text, result.score() == null ? 0 : result.score());
  }
}
