package com.amazonaws.guidance.customersupport;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Helpers for the places where CloudFormation wants a JSON document delivered as a
 * string: IAM policy documents and the gateway custom resource targets.
 *
 * Insertion order is preserved so the emitted string matches what the resources were
 * previously given.
 */
final class Json {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private Json() {
  }

  /** Serializes to compact JSON. */
  static String stringify(final Object value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Unable to serialize value to JSON", e);
    }
  }

  /**
   * Ordered map literal preserving argument order.
   *
   * {@code Map.of}/{@code Map.ofEntries} randomize iteration order per JVM run, which would
   * reorder keys in the synthesized template on every run. Anything that ends up in a template
   * needs to go through here (or {@link #map}) instead.
   */
  @SafeVarargs
  static <V> Map<String, V> ordered(final Map.Entry<String, V>... entries) {
    Map<String, V> result = new LinkedHashMap<>();
    for (Map.Entry<String, V> entry : entries) {
      result.put(entry.getKey(), entry.getValue());
    }
    return result;
  }

  /** Ordered map literal with mixed value types, for building JSON documents field by field. */
  static Map<String, Object> map(final Object... keysAndValues) {
    if (keysAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("Expected alternating keys and values");
    }
    Map<String, Object> result = new LinkedHashMap<>();
    for (int i = 0; i < keysAndValues.length; i += 2) {
      result.put((String) keysAndValues[i], keysAndValues[i + 1]);
    }
    return result;
  }

  /** Reads a tool schema (or any file) from disk as UTF-8. */
  static String readFile(final String path) {
    try {
      return Files.readString(Path.of(path), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("Unable to read " + path, e);
    }
  }
}
