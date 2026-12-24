package com.amazonaws.guidance.customersupport.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Builds and delivers the response CloudFormation waits for on the pre-signed {@code ResponseURL}
 * of a custom resource event.
 *
 * <p>Required fields: Status, PhysicalResourceId, StackId, RequestId, LogicalResourceId.
 * Optional: Reason (for failures) and Data (readable through {@code Fn::GetAtt}).
 */
final class CustomResourceResponse {

  static final String SUCCESS = "SUCCESS";
  static final String FAILED = "FAILED";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final HttpClient HTTP = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(10))
      .build();

  private CustomResourceResponse() {
  }

  /**
   * PUTs the response to the {@code ResponseURL} and returns the body that was sent.
   *
   * @param physicalResourceId the id to record for the resource, or null to keep the one already
   *     on the event (falling back to the logical id for a resource that never got created)
   * @param data attributes to expose through {@code Fn::GetAtt}, or null for none
   */
  static Map<String, Object> send(
      final Map<String, Object> event,
      final String status,
      final String reason,
      final String physicalResourceId,
      final Map<String, String> data,
      final Consumer<String> log) {

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("Status", status);
    body.put("Reason", reason == null ? "" : reason);
    body.put("PhysicalResourceId", resourceId(event, physicalResourceId));
    body.put("StackId", event.get("StackId"));
    body.put("RequestId", event.get("RequestId"));
    body.put("LogicalResourceId", event.get("LogicalResourceId"));
    body.put("Data", data == null ? Map.of() : data);

    String payload = stringify(body);
    log.accept("Sending response: " + payload);

    HttpRequest request = HttpRequest.newBuilder(URI.create(String.valueOf(event.get("ResponseURL"))))
        .header("Content-Type", "application/json")
        .timeout(Duration.ofSeconds(30))
        .PUT(HttpRequest.BodyPublishers.ofString(payload))
        .build();

    try {
      HttpResponse<Void> response = HTTP.send(request, HttpResponse.BodyHandlers.discarding());
      log.accept("Response status: " + response.statusCode());
    } catch (IOException e) {
      throw new UncheckedIOException("Unable to send response to CloudFormation", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted sending response to CloudFormation", e);
    }

    return body;
  }

  private static Object resourceId(final Map<String, Object> event, final String physicalResourceId) {
    if (physicalResourceId != null) {
      return physicalResourceId;
    }
    Object existing = event.get("PhysicalResourceId");
    return existing != null ? existing : event.get("LogicalResourceId");
  }

  private static String stringify(final Map<String, Object> body) {
    try {
      return MAPPER.writeValueAsString(body);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Unable to serialize response body", e);
    }
  }
}
