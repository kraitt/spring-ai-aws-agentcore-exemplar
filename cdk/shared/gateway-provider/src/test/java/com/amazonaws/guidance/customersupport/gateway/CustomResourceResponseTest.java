package com.amazonaws.guidance.customersupport.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The response shape is the contract CloudFormation waits on, so it is asserted against a real
 * PUT rather than the map the code happens to build.
 */
class CustomResourceResponseTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private HttpServer server;
  private BlockingQueue<String> received;
  private String responseUrl;

  @BeforeEach
  void startResponseEndpoint() throws IOException {
    received = new ArrayBlockingQueue<>(1);
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/response", exchange -> {
      received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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

  @Test
  void sendsEveryFieldCloudFormationRequires() throws Exception {
    CustomResourceResponse.send(event(), CustomResourceResponse.SUCCESS, "",
        "gateway-123", Map.of("GatewayId", "gateway-123"), message -> { });

    JsonNode body = put();
    assertEquals("SUCCESS", body.get("Status").asText());
    assertEquals("", body.get("Reason").asText());
    assertEquals("gateway-123", body.get("PhysicalResourceId").asText());
    assertEquals("arn:aws:cloudformation:eu-west-1:123456789012:stack/test/abc", body.get("StackId").asText());
    assertEquals("request-1", body.get("RequestId").asText());
    assertEquals("OrderManagementGateway", body.get("LogicalResourceId").asText());
    assertEquals("gateway-123", body.get("Data").get("GatewayId").asText());
  }

  @Test
  void keepsThePhysicalIdOnTheEventWhenNoneIsSupplied() throws Exception {
    Map<String, Object> event = event();
    event.put("PhysicalResourceId", "gateway-from-create");

    CustomResourceResponse.send(event, CustomResourceResponse.FAILED, "boom", null, null,
        message -> { });

    JsonNode body = put();
    assertEquals("FAILED", body.get("Status").asText());
    assertEquals("boom", body.get("Reason").asText());
    assertEquals("gateway-from-create", body.get("PhysicalResourceId").asText());
    assertEquals(0, body.get("Data").size());
  }

  @Test
  void fallsBackToTheLogicalIdForAResourceThatWasNeverCreated() throws Exception {
    CustomResourceResponse.send(event(), CustomResourceResponse.FAILED, "boom", null, null,
        message -> { });

    assertEquals("OrderManagementGateway", put().get("PhysicalResourceId").asText());
  }

  private JsonNode put() throws Exception {
    String body = received.poll(10, TimeUnit.SECONDS);
    assertNotNull(body, "No response was sent to the ResponseURL");
    return MAPPER.readTree(body);
  }

  private Map<String, Object> event() {
    Map<String, Object> event = new HashMap<>();
    event.put("RequestType", "Create");
    event.put("ResponseURL", responseUrl);
    event.put("StackId", "arn:aws:cloudformation:eu-west-1:123456789012:stack/test/abc");
    event.put("RequestId", "request-1");
    event.put("LogicalResourceId", "OrderManagementGateway");
    return event;
  }
}
