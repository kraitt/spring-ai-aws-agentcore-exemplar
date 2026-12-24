package com.amazonaws.guidance.customersupport.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.http.HttpExecuteRequest;
import software.amazon.awssdk.http.HttpExecuteResponse;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpFullRequest;
import software.amazon.awssdk.http.SdkHttpMethod;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The control plane's HTTP client has to speak every method the AgentCore API uses.
 *
 * <p>{@code UpdatePolicy} and {@code UpdatePolicyEngine} are PATCH operations, and the JDK's
 * {@code HttpURLConnection} - which the SDK's url-connection-client is built on - rejects PATCH
 * outright with {@code ProtocolException: Invalid HTTP method: PATCH}. Nothing catches that in a
 * stubbed test, so the method is driven against a real socket here.
 */
class ControlPlaneHttpClientTest {

  private HttpServer server;
  private BlockingQueue<String> methods;
  private String endpoint;

  @BeforeEach
  void startEndpoint() throws IOException {
    methods = new ArrayBlockingQueue<>(1);
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/policy", exchange -> {
      methods.add(exchange.getRequestMethod());
      exchange.getRequestBody().readAllBytes();
      exchange.sendResponseHeaders(200, -1);
      exchange.close();
    });
    server.start();
    endpoint = "http://" + InetAddress.getLoopbackAddress().getHostAddress()
        + ":" + server.getAddress().getPort() + "/policy";
  }

  @AfterEach
  void stopEndpoint() {
    server.stop(0);
  }

  @Test
  void sendsAPatchTheWayUpdatePolicyDoes() throws Exception {
    byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
    SdkHttpFullRequest request = SdkHttpFullRequest.builder()
        .method(SdkHttpMethod.PATCH)
        .uri(URI.create(endpoint))
        .putHeader("Content-Type", "application/json")
        .putHeader("Content-Length", String.valueOf(body.length))
        .build();

    try (SdkHttpClient client = GatewayProviderHandler.httpClient()) {
      HttpExecuteResponse response = client.prepareRequest(HttpExecuteRequest.builder()
          .request(request)
          .contentStreamProvider(() -> new ByteArrayInputStream(body))
          .build()).call();

      assertEquals(200, response.httpResponse().statusCode());
    }

    String method = methods.poll(10, TimeUnit.SECONDS);
    assertNotNull(method, "The request never reached the endpoint");
    assertEquals("PATCH", method);
  }
}
