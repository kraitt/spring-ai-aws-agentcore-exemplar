package com.amazonaws.guidance.customersupport.gateway;

import com.amazonaws.guidance.customersupport.gateway.GatewayProviderHandler.GatewayTargetSpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GatewayProviderHandlerTest {

  @Test
  void readsTheTargetsTheStackPassesAsAJsonArray() {
    List<GatewayTargetSpec> targets = GatewayProviderHandler.targetSpecs(Map.of(
        "Targets", """
            [
              {"name": "orders", "lambdaArn": "arn:orders", "toolSchema": "[]"},
              {"name": "inventory", "lambdaArn": "arn:inventory", "toolSchema": "[]"}
            ]
            """));

    assertEquals(2, targets.size());
    assertEquals(new GatewayTargetSpec("orders", "arn:orders", "[]"), targets.get(0));
    assertEquals("inventory", targets.get(1).name());
  }

  @Test
  void keepsSupportingTheSingleTargetProperties() {
    List<GatewayTargetSpec> targets = GatewayProviderHandler.targetSpecs(Map.of(
        "TargetName", "orders",
        "LambdaArn", "arn:orders",
        "ToolSchema", "[]"));

    assertEquals(List.of(new GatewayTargetSpec("orders", "arn:orders", "[]")), targets);
  }

  @Test
  void reportsMissingProperties() {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> GatewayProviderHandler.targetSpecs(Map.of("TargetName", "orders")));

    assertEquals("Missing required property: LambdaArn", error.getMessage());
  }
}
