package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockagentruntime.BedrockAgentRuntimeClient;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseRetrievalResult;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseVectorSearchConfiguration;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrievalResultContent;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrieveRequest;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrieveResponse;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BedrockTroubleshootingKnowledgeBaseTest {

  private RetrieveRequest lastRequest;

  @Test
  void retrievesTheRequestedQueryAndNumberOfResults() {
    knowledgeBase(request -> RetrieveResponse.builder().build())
        .query("headphones bluetooth troubleshooting", 3);

    assertEquals("kb-123", lastRequest.knowledgeBaseId());
    assertEquals("headphones bluetooth troubleshooting", lastRequest.retrievalQuery().text());
    KnowledgeBaseVectorSearchConfiguration search =
        lastRequest.retrievalConfiguration().vectorSearchConfiguration();
    assertEquals(3, search.numberOfResults());
  }

  @Test
  void mapsResultsAndDefaultsMissingContentScoreAndMetadata() {
    TroubleshootingKnowledgeBase knowledgeBase = knowledgeBase(request -> RetrieveResponse.builder()
        .retrievalResults(
            KnowledgeBaseRetrievalResult.builder()
                .content(RetrievalResultContent.builder().text("Re-pair the device.").build())
                .score(0.75)
                .metadata(Map.of(
                    "source", Document.fromString("headphones-guide.md"),
                    "page", Document.fromNumber(4)))
                .build(),
            KnowledgeBaseRetrievalResult.builder().build())
        .build());

    assertEquals(
        List.of(
            new KnowledgeBaseResult("Re-pair the device.", 0.75,
                Map.of("source", "headphones-guide.md", "page", BigDecimal.valueOf(4))),
            new KnowledgeBaseResult("", 0, Map.of())),
        knowledgeBase.query("headphones bluetooth troubleshooting", 5));
  }

  @Test
  void reportsRetrievalFailuresAsAKnowledgeBaseError() {
    TroubleshootingKnowledgeBase knowledgeBase = knowledgeBase(request -> {
      throw new IllegalStateException("knowledge base unavailable");
    });

    assertEquals("Error querying knowledge base: knowledge base unavailable",
        assertThrows(IllegalStateException.class,
            () -> knowledgeBase.query("headphones", 5)).getMessage());
  }

  @Test
  void refusesToQueryWithoutAConfiguredKnowledgeBaseId() {
    BedrockTroubleshootingKnowledgeBase knowledgeBase =
        new BedrockTroubleshootingKnowledgeBase(null, "  ");

    assertEquals("KNOWLEDGE_BASE_ID environment variable not set",
        assertThrows(IllegalStateException.class,
            () -> knowledgeBase.query("headphones", 5)).getMessage());
  }

  private BedrockTroubleshootingKnowledgeBase knowledgeBase(
      Function<RetrieveRequest, RetrieveResponse> retrieve) {
    BedrockAgentRuntimeClient client = new BedrockAgentRuntimeClient() {
      @Override
      public RetrieveResponse retrieve(RetrieveRequest request) {
        lastRequest = request;
        return retrieve.apply(request);
      }

      @Override
      public String serviceName() {
        return BedrockAgentRuntimeClient.SERVICE_NAME;
      }

      @Override
      public void close() {
        // nothing to release in tests
      }
    };
    return new BedrockTroubleshootingKnowledgeBase(client, "kb-123");
  }
}
