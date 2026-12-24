package com.amazonaws.guidance.customersupport.gateway;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.SchemaDefinition;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.SchemaType;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ToolDefinition;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolSchemasTest {

  private final List<ToolDefinition> tools = ToolSchemas.inlinePayload(fixture("/tool-schema.json"));

  @Test
  void mapsEveryToolInTheDocument() {
    assertEquals(2, tools.size());
    assertEquals("get_orders", tools.get(0).name());
    assertEquals("get_orders_summary", tools.get(1).name());
    assertEquals("Query orders with various filters.", tools.get(0).description());
  }

  @Test
  void mapsScalarProperties() {
    SchemaDefinition input = tools.get(0).inputSchema();

    assertEquals(SchemaType.OBJECT, input.type());
    assertEquals(SchemaType.STRING, input.properties().get("customer_id").type());
    assertEquals("Filter orders by customer ID",
        input.properties().get("customer_id").description());
    assertEquals(SchemaType.INTEGER, input.properties().get("limit").type());
    assertEquals(List.of("customer_id"), input.required());
  }

  @Test
  void mapsArrayItemsAndNestedObjects() {
    SchemaDefinition input = tools.get(0).inputSchema();

    SchemaDefinition tags = input.properties().get("tags");
    assertEquals(SchemaType.ARRAY, tags.type());
    assertEquals(SchemaType.STRING, tags.items().type());

    SchemaDefinition shipping = input.properties().get("shipping");
    assertEquals(SchemaType.OBJECT, shipping.type());
    assertEquals(SchemaType.STRING, shipping.properties().get("carrier").type());
    assertEquals(List.of("carrier"), shipping.required());
  }

  @Test
  void leavesAbsentFieldsUnset() {
    SchemaDefinition input = tools.get(1).inputSchema();

    assertTrue(input.properties().isEmpty());
    assertTrue(input.required().isEmpty());
    assertNull(input.items());
    assertNull(tools.get(0).outputSchema());
  }

  @Test
  void rejectsADocumentThatIsNotAnArrayOfTools() {
    assertThrows(IllegalArgumentException.class, () -> ToolSchemas.inlinePayload("{}"));
    assertThrows(IllegalArgumentException.class, () -> ToolSchemas.inlinePayload("not json"));
  }

  private static String fixture(final String resource) {
    try (InputStream stream = ToolSchemasTest.class.getResourceAsStream(resource)) {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
