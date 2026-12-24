package com.amazonaws.guidance.customersupport.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.AccessDeniedException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.DeleteGatewayRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.DeleteGatewayResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetGatewayRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetGatewayResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListGatewayTargetsRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListGatewayTargetsResponse;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DELETE runs while a stack is coming down, most often rolling back a CREATE that just failed.
 * Returning FAILED from it strands the stack in ROLLBACK_FAILED, which needs manual recovery and
 * leaves the operator with less than they had - so the whole path aims for SUCCESS.
 */
class GatewayProviderDeleteTest {

  private static final String LOGICAL_ID = "OrderManagementGateway";

  private HttpServer server;
  private String responseUrl;
  private StubControlPlane control;

  @BeforeEach
  void startResponseEndpoint() throws IOException {
    control = new StubControlPlane();
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/response", exchange -> {
      exchange.getRequestBody().readAllBytes();
      exchange.sendResponseHeaders(200, -1);
      exchange.close();
    });
    server.start();
    responseUrl = "http://" + InetAddress.getLoopbackAddress().getHostAddress()
        + ":" + server.getAddress().getPort() + "/response";
  }

  @AfterEach
  void stopResponseEndpoint() {
    server.stop(0);
  }

  /**
   * A CREATE that fails before {@code CreateGateway} has no gateway id to report, so the response
   * carries the logical id instead and the rollback DELETE arrives holding that. Calling the
   * control plane with it asks after a gateway that was never made.
   */
  @Test
  void treatsADeleteOfAResourceThatWasNeverCreatedAsDone() {
    Map<String, Object> response = new GatewayProviderHandler(control)
        .handleRequest(deleteEvent(LOGICAL_ID), null);

    assertEquals(CustomResourceResponse.SUCCESS, response.get("Status"));
    assertEquals(List.of(), control.calls,
        "The control plane was called with an id that is not a gateway id");
  }

  @Test
  void doesNotWedgeStackDeletionWhenTheControlPlaneRefusesTheCall() {
    control.failure = AccessDeniedException.builder()
        .message("is not authorized to perform: bedrock-agentcore:ListGatewayTargets")
        .build();

    Map<String, Object> response = new GatewayProviderHandler(control)
        .handleRequest(deleteEvent("order-management-gateway-abc1234567"), null);

    assertEquals(CustomResourceResponse.SUCCESS, response.get("Status"));
    assertTrue(control.calls.contains("listGatewayTargets"), "The delete was never attempted");
  }

  private Map<String, Object> deleteEvent(final String physicalResourceId) {
    Map<String, Object> event = new HashMap<>();
    event.put("RequestType", "Delete");
    event.put("ResponseURL", responseUrl);
    event.put("StackId", "arn:aws:cloudformation:eu-west-1:123456789012:stack/test/abc");
    event.put("RequestId", "request-1");
    event.put("LogicalResourceId", LOGICAL_ID);
    event.put("PhysicalResourceId", physicalResourceId);
    event.put("ResourceProperties", Map.of());
    return event;
  }

  /** Records what the handler asked of the control plane, and can refuse it the way IAM does. */
  private static final class StubControlPlane implements BedrockAgentCoreControlClient {

    private final List<String> calls = new ArrayList<>();
    private RuntimeException failure;

    @Override
    public ListGatewayTargetsResponse listGatewayTargets(final ListGatewayTargetsRequest request) {
      calls.add("listGatewayTargets");
      if (failure != null) {
        throw failure;
      }
      return ListGatewayTargetsResponse.builder().items(List.of()).build();
    }

    @Override
    public GetGatewayResponse getGateway(final GetGatewayRequest request) {
      calls.add("getGateway");
      if (failure != null) {
        throw failure;
      }
      return GetGatewayResponse.builder().build();
    }

    @Override
    public DeleteGatewayResponse deleteGateway(final DeleteGatewayRequest request) {
      calls.add("deleteGateway");
      if (failure != null) {
        throw failure;
      }
      return DeleteGatewayResponse.builder().build();
    }

    @Override
    public String serviceName() {
      return "bedrock-agentcore-control";
    }

    @Override
    public void close() {
    }
  }
}
