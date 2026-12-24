package com.amazonaws.guidance.customersupport.lambdaruntime;

import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Lambda Runtime API loop a natively compiled gateway target runs as its entry point.
 *
 * <p>A jar deployed to the managed Java runtime never sees this: Lambda starts a JVM, and its
 * own runtime client polls for invocations and calls the handler. A native binary is deployed
 * as a custom runtime instead - Lambda starts the binary and nothing else - so the binary is
 * responsible for the polling itself. That is all this class is.
 *
 * <p>The obvious alternative is {@code aws-lambda-java-runtime-interface-client}, which is the
 * same loop maintained by AWS. It is not used here because it reaches the Runtime API through a
 * bundled JNI library and ships no GraalVM reachability metadata, so putting it in a native
 * image means hand-written JNI configuration and extracting a {@code .so} into the image. The
 * protocol below is four HTTP calls against a loopback endpoint; implementing it directly costs
 * less than configuring around that.
 *
 * @see <a href="https://docs.aws.amazon.com/lambda/latest/dg/runtimes-api.html">Lambda runtime
 *     API</a>
 */
public final class NativeLambdaRuntime {

  /** Set by Lambda to {@code host:port}; its absence means this is not running in Lambda. */
  static final String API_ENDPOINT_VARIABLE = "AWS_LAMBDA_RUNTIME_API";

  private static final String INVOCATION_PATH = "/2018-06-01/runtime/invocation/";

  private static final String NEXT_PATH = INVOCATION_PATH + "next";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final TypeReference<Map<String, Object>> EVENT_TYPE = new TypeReference<>() {
  };

  private final URI endpoint;

  private final HttpClient http;

  NativeLambdaRuntime(final URI endpoint, final HttpClient http) {
    this.endpoint = endpoint;
    this.http = http;
  }

  /**
   * Serves invocations until the execution environment is torn down, which is the only way this
   * returns: Lambda freezes the process between invocations and kills it when the environment
   * is reclaimed, so there is no shutdown path to run here.
   *
   * <p>A handler that throws is reported as a function error and the loop continues, matching
   * the managed runtime. A failure of the Runtime API itself is not caught - it means the
   * environment is gone, and dying is what lets Lambda replace it.
   *
   * @param handler the tool implementation, called once per invocation
   */
  public static void run(final RequestHandler<Map<String, Object>, Map<String, Object>> handler) {
    String api = System.getenv(API_ENDPOINT_VARIABLE);
    if (api == null || api.isBlank()) {
      throw new IllegalStateException(API_ENDPOINT_VARIABLE
          + " is not set - this binary is the Lambda runtime and only runs inside Lambda");
    }
    NativeLambdaRuntime runtime =
        new NativeLambdaRuntime(URI.create("http://" + api), HttpClient.newHttpClient());
    while (true) {
      runtime.serveOne(handler);
    }
  }

  /**
   * Blocks for the next invocation, runs the handler and posts back either the result or the
   * failure. Package-private so a test can drive a single pass against a stub endpoint.
   */
  void serveOne(final RequestHandler<Map<String, Object>, Map<String, Object>> handler) {
    HttpResponse<String> invocation = send(HttpRequest.newBuilder(endpoint.resolve(NEXT_PATH))
        .GET()
        // The next invocation may be minutes away, or hours; a timeout here would be a bug
        .build());
    String requestId = RuntimeContext.header(invocation.headers(), RuntimeContext.REQUEST_ID_HEADER);
    try {
      Map<String, Object> event = readEvent(invocation.body());
      Map<String, Object> result =
          handler.handleRequest(event, new RuntimeContext(invocation.headers()));
      post(INVOCATION_PATH + requestId + "/response", writeJson(result));
    } catch (Throwable e) {
      // Reported rather than rethrown: the sandbox is still healthy, and the caller is owed a
      // response. The managed Java runtime shows the same behaviour for a throwing handler.
      //
      // Throwable, not Exception, so that an Error reaches the caller as a function error
      // instead of killing the process - which is all Lambda can say about a binary that
      // exits, and says nothing about why. A native image raises Errors the JVM never does:
      // a payload type missing from the image's reflection metadata is one.
      post(INVOCATION_PATH + requestId + "/error", writeJson(errorPayload(e)));
    }
  }

  /**
   * Reads the invocation payload. The gateway always sends a JSON object, and an empty body is
   * treated as an empty one rather than an error so a bare test invocation still reaches the
   * handler.
   */
  private static Map<String, Object> readEvent(final String body) {
    if (body == null || body.isBlank()) {
      return Map.of();
    }
    try {
      return MAPPER.readValue(body, EVENT_TYPE);
    } catch (IOException e) {
      throw new UncheckedIOException("Unable to parse the invocation payload as JSON", e);
    }
  }

  /** The error shape the Runtime API renders into the caller's error response. */
  private static Map<String, Object> errorPayload(final Throwable e) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("errorMessage", String.valueOf(e.getMessage()));
    payload.put("errorType", e.getClass().getName());
    payload.put("stackTrace", Arrays.stream(e.getStackTrace())
        .map(StackTraceElement::toString)
        .toList());
    return payload;
  }

  private void post(final String path, final String body) {
    send(HttpRequest.newBuilder(endpoint.resolve(path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build());
  }

  private HttpResponse<String> send(final HttpRequest request) {
    try {
      return http.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new UncheckedIOException("Lambda runtime API call failed: " + request.uri(), e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted calling the Lambda runtime API", e);
    }
  }

  private static String writeJson(final Map<String, Object> value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (IOException e) {
      throw new UncheckedIOException("Unable to serialize the invocation response", e);
    }
  }
}
