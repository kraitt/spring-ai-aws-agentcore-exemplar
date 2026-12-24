package com.amazonaws.guidance.customersupport.lambdaruntime;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeLambdaRuntimeTest {

  private static final String REQUEST_ID = "8476a536-e9f4-11e8-9739-2dfe598c3fcd";

  @Test
  void postsTheHandlerResultBackToTheInvocation() throws IOException {
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withInvocation("{\"customer_id\":\"cust001\"}")
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)) {

      runtime(api).serveOne((event, context) -> {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("statusCode", 200);
        result.put("echo", event);
        return result;
      });

      assertEquals("/2018-06-01/runtime/invocation/" + REQUEST_ID + "/response", api.postedPath());
      assertEquals("{\"statusCode\":200,\"echo\":{\"customer_id\":\"cust001\"}}", api.postedBody());
    }
  }

  @Test
  void passesTheEventThroughAsAMap() throws IOException {
    AtomicReference<Map<String, Object>> received = new AtomicReference<>();
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withInvocation("{\"status\":\"shipped\",\"limit\":5}")
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)) {

      runtime(api).serveOne(record(received, Map.of()));

      assertEquals(Map.of("status", "shipped", "limit", 5), received.get());
    }
  }

  @Test
  void treatsAnEmptyPayloadAsAnEmptyEvent() throws IOException {
    AtomicReference<Map<String, Object>> received = new AtomicReference<>();
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withInvocation("")
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)) {

      runtime(api).serveOne(record(received, Map.of()));

      assertEquals(Map.of(), received.get());
    }
  }

  @Test
  void reportsAThrowingHandlerAsAnInvocationError() throws IOException {
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)) {

      runtime(api).serveOne((event, context) -> {
        throw new IllegalStateException("knowledge base unavailable");
      });

      assertEquals("/2018-06-01/runtime/invocation/" + REQUEST_ID + "/error", api.postedPath());
      assertTrue(api.postedBody().contains("knowledge base unavailable"), api.postedBody());
      assertTrue(api.postedBody().contains("java.lang.IllegalStateException"), api.postedBody());
    }
  }

  /** An Error is reported like any other failure rather than being left to kill the process. */
  @Test
  void reportsAThrownErrorAsAnInvocationError() throws IOException {
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)) {

      runtime(api).serveOne((event, context) -> {
        throw new NoSuchMethodError("Order.orderId()");
      });

      assertEquals("/2018-06-01/runtime/invocation/" + REQUEST_ID + "/error", api.postedPath());
      assertTrue(api.postedBody().contains("Order.orderId()"), api.postedBody());
    }
  }

  @Test
  void exposesTheInvokedToolNameThroughTheClientContext() throws IOException {
    AtomicReference<Context> received = new AtomicReference<>();
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)
        .withHeader("Lambda-Runtime-Client-Context",
            "{\"custom\":{\"bedrockAgentCoreToolName\":\"orders___get_orders_summary\"}}")) {

      runtime(api).serveOne(captureContext(received));

      assertEquals("orders___get_orders_summary",
          received.get().getClientContext().getCustom().get("bedrockAgentCoreToolName"));
    }
  }

  @Test
  void acceptsABase64EncodedClientContext() throws IOException {
    AtomicReference<Context> received = new AtomicReference<>();
    String encoded = java.util.Base64.getEncoder().encodeToString(
        "{\"custom\":{\"bedrockAgentCoreToolName\":\"orders___get_orders\"}}".getBytes());
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)
        .withHeader("Lambda-Runtime-Client-Context", encoded)) {

      runtime(api).serveOne(captureContext(received));

      assertEquals("orders___get_orders",
          received.get().getClientContext().getCustom().get("bedrockAgentCoreToolName"));
    }
  }

  @Test
  void leavesTheClientContextNullWhenTheInvocationCarriesNone() throws IOException {
    AtomicReference<Context> received = new AtomicReference<>();
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)) {

      runtime(api).serveOne(captureContext(received));

      assertNull(received.get().getClientContext());
    }
  }

  @Test
  void reportsTheRequestIdAndTheTimeLeftOnTheContext() throws IOException {
    AtomicReference<Context> received = new AtomicReference<>();
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)
        .withHeader("Lambda-Runtime-Deadline-Ms",
            String.valueOf(System.currentTimeMillis() + 30_000))
        .withHeader("Lambda-Runtime-Invoked-Function-Arn", "arn:aws:lambda:eu-west-1:1:f:orders")) {

      runtime(api).serveOne(captureContext(received));

      assertEquals(REQUEST_ID, received.get().getAwsRequestId());
      assertEquals("arn:aws:lambda:eu-west-1:1:f:orders", received.get().getInvokedFunctionArn());
      assertTrue(received.get().getRemainingTimeInMillis() > 0);
      assertNotNull(received.get().getLogger());
    }
  }

  /** A deadline already past leaves no time rather than a negative one. */
  @Test
  void clampsAnExpiredDeadlineToZero() throws IOException {
    AtomicReference<Context> received = new AtomicReference<>();
    try (StubRuntimeApi api = new StubRuntimeApi()
        .withHeader("Lambda-Runtime-Aws-Request-Id", REQUEST_ID)
        .withHeader("Lambda-Runtime-Deadline-Ms",
            String.valueOf(System.currentTimeMillis() - 1_000))) {

      runtime(api).serveOne(captureContext(received));

      assertEquals(0, received.get().getRemainingTimeInMillis());
    }
  }

  private static NativeLambdaRuntime runtime(final StubRuntimeApi api) {
    return new NativeLambdaRuntime(api.endpoint(), HttpClient.newHttpClient());
  }

  private static RequestHandler<Map<String, Object>, Map<String, Object>> record(
      final AtomicReference<Map<String, Object>> received, final Map<String, Object> result) {
    return (event, context) -> {
      received.set(new LinkedHashMap<>(event));
      return result;
    };
  }

  private static RequestHandler<Map<String, Object>, Map<String, Object>> captureContext(
      final AtomicReference<Context> received) {
    return (event, context) -> {
      received.set(context);
      return Map.of();
    };
  }
}
