package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagentruntime.BedrockAgentRuntimeClient;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseRetrievalResult;
import software.amazon.awssdk.services.bedrockagentruntime.model.KnowledgeBaseVectorSearchConfiguration;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrievalResultContent;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrieveRequest;
import software.amazon.awssdk.services.bedrockagentruntime.model.RetrieveResponse;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BedrockBrowsingKnowledgeBaseTest {

  private RetrieveRequest lastRequest;

  @Test
  void scopesTheRetrievalToTheUpperCasedCustomerId() {
    knowledgeBase(request -> RetrieveResponse.builder().build()).sessions("cust007", 3);

    assertEquals("kb-123", lastRequest.knowledgeBaseId());
    KnowledgeBaseVectorSearchConfiguration search =
        lastRequest.retrievalConfiguration().vectorSearchConfiguration();
    assertEquals(3, search.numberOfResults());
    assertEquals("customer_id", search.filter().equalsValue().key());
    assertEquals("CUST007", search.filter().equalsValue().value().asString());
  }

  @Test
  void mapsResultsToSessionsAndDefaultsMissingContentAndScore() {
    BrowsingKnowledgeBase knowledgeBase = knowledgeBase(request -> RetrieveResponse.builder()
        .retrievalResults(
            KnowledgeBaseRetrievalResult.builder()
                .content(RetrievalResultContent.builder().text("viewed laptop-pro").build())
                .score(0.75)
                .build(),
            KnowledgeBaseRetrievalResult.builder().build())
        .build());

    assertEquals(
        List.of(new BrowsingSession("viewed laptop-pro", 0.75),
            new BrowsingSession("No content available", 0)),
        knowledgeBase.sessions("cust007", 5));
  }

  @Test
  void reportsRetrievalFailuresAsNoSessions() {
    BrowsingKnowledgeBase knowledgeBase = knowledgeBase(request -> {
      throw new IllegalStateException("knowledge base unavailable");
    });

    assertTrue(knowledgeBase.sessions("cust007", 5).isEmpty());
  }

  private BedrockBrowsingKnowledgeBase knowledgeBase(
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
    return new BedrockBrowsingKnowledgeBase(client, "kb-123");
  }
}
