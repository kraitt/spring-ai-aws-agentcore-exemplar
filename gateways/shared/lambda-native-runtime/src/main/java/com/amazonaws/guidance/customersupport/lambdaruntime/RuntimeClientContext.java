package com.amazonaws.guidance.customersupport.lambdaruntime;

import com.amazonaws.services.lambda.runtime.Client;
import com.amazonaws.services.lambda.runtime.ClientContext;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The {@code Lambda-Runtime-Client-Context} header, parsed.
 *
 * <p>This is how a gateway target learns which of its tools was called: AgentCore Gateway invokes
 * the function with {@code bedrockAgentCoreToolName} in the client context's custom map, and the
 * handlers read it from there.
 */
final class RuntimeClientContext implements ClientContext {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final TypeReference<Map<String, Object>> OBJECT_TYPE = new TypeReference<>() {
  };

  private final Map<String, String> custom;

  private final Map<String, String> environment;

  private RuntimeClientContext(final Map<String, String> custom,
      final Map<String, String> environment) {
    this.custom = custom;
    this.environment = environment;
  }

  /**
   * Parses the header, or returns null when the invocation carried no client context - which is
   * what {@link com.amazonaws.services.lambda.runtime.Context#getClientContext()} returns on the
   * managed runtime in that case, and what the handlers already expect.
   *
   * <p>The Runtime API hands this over as JSON. It reaches Lambda base64-encoded, through
   * {@code X-Amz-Client-Context} on the Invoke call, so that encoding is accepted too rather
   * than trusting one side of a decode this code does not own.
   */
  static ClientContext parse(final String header) {
    if (header == null || header.isBlank()) {
      return null;
    }
    Map<String, Object> parsed = read(header.strip());
    return new RuntimeClientContext(strings(parsed.get("custom")), strings(parsed.get("env")));
  }

  private static Map<String, Object> read(final String header) {
    String json = header.startsWith("{")
        ? header
        : new String(Base64.getDecoder().decode(header), StandardCharsets.UTF_8);
    try {
      return MAPPER.readValue(json, OBJECT_TYPE);
    } catch (IOException e) {
      throw new IllegalStateException("Unable to parse the invocation client context", e);
    }
  }

  /** Flattens one of the header's nested objects to the string map the interface declares. */
  private static Map<String, String> strings(final Object value) {
    Map<String, String> flattened = new LinkedHashMap<>();
    if (value instanceof Map<?, ?> map) {
      map.forEach((key, entry) -> flattened.put(String.valueOf(key), String.valueOf(entry)));
    }
    return flattened;
  }

  /**
   * Always null. The mobile SDK's application and device details are the only thing this carries,
   * and no handler reads them.
   */
  @Override
  public Client getClient() {
    return null;
  }

  @Override
  public Map<String, String> getCustom() {
    return custom;
  }

  @Override
  public Map<String, String> getEnvironment() {
    return environment;
  }
}
