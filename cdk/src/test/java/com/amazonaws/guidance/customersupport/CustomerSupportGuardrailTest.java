package com.amazonaws.guidance.customersupport;

import org.junit.jupiter.api.Test;
import software.amazon.awscdk.App;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.assertions.Capture;
import software.amazon.awscdk.assertions.Match;
import software.amazon.awscdk.assertions.Template;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Covers what the guardrail denies, and the limits Bedrock would only report at deploy time. */
class CustomerSupportGuardrailTest {

  private static Template synthesised() {
    Stack stack = new Stack(new App(), "TestStack");
    new CustomerSupportGuardrail(stack, "Guardrail");
    return Template.fromStack(stack);
  }

  @Test
  void deniesFraudAgainstTheStoreWithinBedrocksLengthLimits() {
    Capture definition = new Capture();
    Capture examples = new Capture();

    synthesised().hasResourceProperties("AWS::Bedrock::Guardrail", Map.of(
        "TopicPolicyConfig", Map.of("TopicsConfig", List.of(Map.of(
            "Name", "RefundAndPaymentFraud",
            "Type", "DENY",
            "Definition", definition,
            "Examples", examples)))));

    assertTrue(definition.asString().length() <= 200, "a topic definition is capped at 200 characters");
    assertTrue(examples.asArray().size() <= 5, "a topic is capped at 5 examples");
    examples.asArray().forEach(example ->
        assertTrue(example.toString().length() <= 100, "an example is capped at 100 characters"));
  }

  /** Masking would have the advisor echo the customer's own prompt back as the answer. */
  @Test
  void blocksCardNumbersRatherThanMaskingThem() {
    synthesised().hasResourceProperties("AWS::Bedrock::Guardrail", Map.of(
        "SensitiveInformationPolicyConfig", Map.of("PiiEntitiesConfig", List.of(
            Map.of("Type", "CREDIT_DEBIT_CARD_NUMBER", "Action", "BLOCK")))));
  }

  /** The fingerprint is the only thing that makes an edited guardrail reach the runtimes. */
  @Test
  void mintsAVersionThatChangesWithTheConfiguration() {
    synthesised().hasResourceProperties("AWS::Bedrock::GuardrailVersion", Map.of(
        "Description", Match.stringLikeRegexp("Snapshot of guardrail configuration [0-9a-f]{12}")));
  }
}
