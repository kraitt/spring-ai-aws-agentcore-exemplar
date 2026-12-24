package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.bedrockagentruntime.BedrockAgentRuntimeClient;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseQuery;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseRetrievalConfiguration;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseRetrievalResult;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseVectorSearchConfiguration;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrieveRequest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Retrieves troubleshooting content from a Bedrock Knowledge Base with the retrieve API. */
public final class BedrockTroubleshootingKnowledgeBase implements TroubleshootingKnowledgeBase {

  static final String KNOWLEDGE_BASE_ID_VARIABLE = "KNOWLEDGE_BASE_ID";

  private final BedrockAgentRuntimeClient client;
  private final String knowledgeBaseId;

  BedrockTroubleshootingKnowledgeBase(BedrockAgentRuntimeClient client, String knowledgeBaseId) {
    this.client = client;
    this.knowledgeBaseId = knowledgeBaseId;
  }

  /** Builds the production instance, reading the knowledge base id from the function environment. */
  public static BedrockTroubleshootingKnowledgeBase fromEnvironment() {
    return new BedrockTroubleshootingKnowledgeBase(
        BedrockAgentRuntimeClient.builder()
            .httpClientBuilder(UrlConnectionHttpClient.builder())
            .build(),
        System.getenv(KNOWLEDGE_BASE_ID_VARIABLE));
  }

  @Override
  public List<KnowledgeBaseResult> query(String query, int maxResults) {
    if (knowledgeBaseId == null || knowledgeBaseId.isBlank()) {
      throw new IllegalStateException(
          KNOWLEDGE_BASE_ID_VARIABLE + " environment variable not set");
    }

    try {
      return client.retrieve(retrieveRequest(query, maxResults)).retrievalResults().stream()
          .map(BedrockTroubleshootingKnowledgeBase::toResult)
          .toList();
    } catch (RuntimeException e) {
      // Surfaced to the agent as a tool error rather than swallowed, so a misconfigured or
      // unavailable Knowledge Base is visible instead of looking like an empty result set.
      throw new IllegalStateException("Error querying knowledge base: " + e.getMessage(), e);
    }
  }

  private RetrieveRequest retrieveRequest(String query, int maxResults) {
    return RetrieveRequest.builder()
        .knowledgeBaseId(knowledgeBaseId)
        .retrievalQuery(KnowledgeBaseQuery.builder().text(query).build())
        .retrievalConfiguration(KnowledgeBaseRetrievalConfiguration.builder()
            .vectorSearchConfiguration(KnowledgeBaseVectorSearchConfiguration.builder()
                .numberOfResults(maxResults)
                .build())
            .build())
        .build();
  }

  private static KnowledgeBaseResult toResult(KnowledgeBaseRetrievalResult result) {
    String text = result.content() == null || result.content().text() == null
        ? ""
        : result.content().text();
    return new KnowledgeBaseResult(
        text,
        result.score() == null ? 0 : result.score(),
        unwrap(result.metadata()));
  }

  /** Converts the SDK's {@link Document} metadata into values Jackson can serialize directly. */
  private static Map<String, Object> unwrap(Map<String, Document> metadata) {
    if (metadata == null || metadata.isEmpty()) {
      return Map.of();
    }
    Map<String, Object> unwrapped = new LinkedHashMap<>();
    metadata.forEach((key, value) -> unwrapped.put(key, unwrap(value)));
    return unwrapped;
  }

  private static Object unwrap(Document document) {
    if (document == null || document.isNull()) {
      return null;
    }
    if (document.isString()) {
      return document.asString();
    }
    if (document.isBoolean()) {
      return document.asBoolean();
    }
    if (document.isNumber()) {
      return document.asNumber().bigDecimalValue();
    }
    if (document.isList()) {
      return document.asList().stream()
          .map(BedrockTroubleshootingKnowledgeBase::unwrap)
          .toList();
    }
    if (document.isMap()) {
      return unwrap(document.asMap());
    }
    return document.toString();
  }
}
