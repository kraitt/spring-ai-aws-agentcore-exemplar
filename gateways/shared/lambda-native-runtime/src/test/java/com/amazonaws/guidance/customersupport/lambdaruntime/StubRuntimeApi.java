package com.amazonaws.guidance.customersupport.lambdaruntime;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A stand-in for the Lambda Runtime API on loopback, serving one queued invocation and recording
 * whatever the runtime posts back.
 */
final class StubRuntimeApi implements AutoCloseable {

  private final HttpServer server;

  private final Map<String, String> invocationHeaders = new LinkedHashMap<>();

  private String invocationBody = "{}";

  private String postedPath;

  private String postedBody;

  StubRuntimeApi() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/2018-06-01/runtime/invocation/", this::handle);
    server.start();
  }

  URI endpoint() {
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  StubRuntimeApi withInvocation(final String body) {
    invocationBody = body;
    return this;
  }

  StubRuntimeApi withHeader(final String name, final String value) {
    invocationHeaders.put(name, value);
    return this;
  }

  /** The path the runtime posted the outcome to, which is what says success from failure. */
  String postedPath() {
    return postedPath;
  }

  String postedBody() {
    return postedBody;
  }

  private void handle(final HttpExchange exchange) throws IOException {
    if (exchange.getRequestURI().getPath().endsWith("/next")) {
      invocationHeaders.forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
      respond(exchange, invocationBody);
      return;
    }
    postedPath = exchange.getRequestURI().getPath();
    try (InputStream body = exchange.getRequestBody()) {
      postedBody = new String(body.readAllBytes(), StandardCharsets.UTF_8);
    }
    respond(exchange, "");
  }

  private static void respond(final HttpExchange exchange, final String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(200, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
