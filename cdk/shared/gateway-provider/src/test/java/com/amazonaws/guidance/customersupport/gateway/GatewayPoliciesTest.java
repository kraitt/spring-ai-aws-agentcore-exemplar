package com.amazonaws.guidance.customersupport.gateway;

import com.amazonaws.guidance.customersupport.gateway.GatewayPolicies.PolicySpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayPoliciesTest {

  @Test
  void readsThePoliciesTheStackPassesAsAJsonArray() {
    List<PolicySpec> specs = GatewayPolicies.policySpecs(Map.of(
        "Policies", """
            [
              {"name": "AllowCustomers", "description": "baseline",
               "statement": "permit(principal, action, resource is AgentCore::Gateway);",
               "validationMode": "IGNORE_ALL_FINDINGS"},
              {"name": "BlockCustomer",
               "statement": "forbid(principal, action, resource is AgentCore::Gateway);"}
            ]
            """));

    assertEquals(2, specs.size());
    assertEquals("AllowCustomers", specs.get(0).name());
    assertEquals("baseline", specs.get(0).description());
    assertEquals("IGNORE_ALL_FINDINGS", specs.get(0).validationMode());
    assertEquals("BlockCustomer", specs.get(1).name());
    assertNull(specs.get(1).validationMode(), "an unset validation mode leaves the API default");
  }

  /** A gateway that declares no policies keeps the behaviour it had before policies existed. */
  @Test
  void treatsAStackWithoutPoliciesAsHavingNone() {
    assertTrue(GatewayPolicies.policySpecs(Map.of("GatewayName", "orders")).isEmpty());
    assertTrue(GatewayPolicies.policySpecs(Map.of("Policies", "")).isEmpty());
  }

  @Test
  void refusesAPolicyWithNoStatement() {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> GatewayPolicies.policySpecs(Map.of("Policies", """
            [{"name": "BlockCustomer"}]
            """)));

    assertEquals("Policy BlockCustomer has no statement", error.getMessage());
  }

  @Test
  void refusesAPolicyWithNoName() {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> GatewayPolicies.policySpecs(Map.of("Policies", """
            [{"statement": "permit(principal, action, resource is AgentCore::Gateway);"}]
            """)));

    assertEquals("Every policy needs a name", error.getMessage());
  }

  @Test
  void refusesPoliciesThatAreNotAJsonArray() {
    assertThrows(IllegalArgumentException.class,
        () -> GatewayPolicies.policySpecs(Map.of("Policies", """
            {"name": "BlockCustomer"}
            """)));
  }

  /** Delete recovers the engine from the ARN the gateway points at, so the parse has to hold. */
  @Test
  void readsTheEngineIdOutOfItsArn() {
    assertEquals("OrderManagementGateway_abc-8nl9_1_zpw", GatewayPolicies.engineIdFromArn(
        "arn:aws:bedrock-agentcore:eu-west-1:123456789012:policy-engine"
            + "/OrderManagementGateway_abc-8nl9_1_zpw"));
  }

  @Test
  void treatsAMissingEngineArnAsNoEngine() {
    assertNull(GatewayPolicies.engineIdFromArn(null));
    assertNull(GatewayPolicies.engineIdFromArn(""));
    assertNull(GatewayPolicies.engineIdFromArn("not-an-arn"));
  }
}
