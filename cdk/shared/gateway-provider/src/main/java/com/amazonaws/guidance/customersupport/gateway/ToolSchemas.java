package com.amazonaws.guidance.customersupport.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.SchemaDefinition;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ToolDefinition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts the JSON tool schemas kept under {@code gateway/schemas} into the typed model the
 * AgentCore control plane expects.
 *
 * <p>The Java SDK models the inline tool payload explicitly rather than accepting a parsed JSON
 * document as-is, so each schema field is mapped across here. The accepted shape is the
 * JSON Schema subset AgentCore supports: {@code type}, {@code description}, {@code properties},
 * {@code required} and {@code items}.
 */
final class ToolSchemas {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private ToolSchemas() {
  }

  /**
   * Parses a tool schema document into the inline payload of a gateway target.
   *
   * @param json a JSON array of tool definitions, as stored in {@code gateway/schemas}
   */
  static List<ToolDefinition> inlinePayload(final String json) {
    JsonNode root = read(json);
    if (!root.isArray()) {
      throw new IllegalArgumentException("Tool schema must be a JSON array of tool definitions");
    }

    List<ToolDefinition> tools = new ArrayList<>();
    for (JsonNode tool : root) {
      tools.add(toolDefinition(tool));
    }
    return tools;
  }

  private static ToolDefinition toolDefinition(final JsonNode node) {
    ToolDefinition.Builder builder = ToolDefinition.builder()
        .name(text(node, "name"))
        .description(text(node, "description"))
        .inputSchema(schemaDefinition(node.get("inputSchema")));
    if (node.hasNonNull("outputSchema")) {
      builder.outputSchema(schemaDefinition(node.get("outputSchema")));
    }
    return builder.build();
  }

  private static SchemaDefinition schemaDefinition(final JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }

    SchemaDefinition.Builder builder = SchemaDefinition.builder()
        .type(text(node, "type"))
        .description(text(node, "description"));

    JsonNode properties = node.get("properties");
    if (properties != null && properties.isObject()) {
      Map<String, SchemaDefinition> mapped = new LinkedHashMap<>();
      properties.properties().forEach(property ->
          mapped.put(property.getKey(), schemaDefinition(property.getValue())));
      builder.properties(mapped);
    }

    JsonNode required = node.get("required");
    if (required != null && required.isArray()) {
      List<String> names = new ArrayList<>();
      required.forEach(name -> names.add(name.asText()));
      builder.required(names);
    }

    if (node.hasNonNull("items")) {
      builder.items(schemaDefinition(node.get("items")));
    }

    return builder.build();
  }

  /** Returns the field as text, or null so the SDK leaves it unset. */
  private static String text(final JsonNode node, final String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  static JsonNode read(final String json) {
    try {
      return MAPPER.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Unable to parse JSON: " + e.getOriginalMessage(), e);
    }
  }
}
