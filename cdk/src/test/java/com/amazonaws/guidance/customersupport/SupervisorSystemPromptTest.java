package com.amazonaws.guidance.customersupport;

import org.junit.jupiter.api.Test;
import software.amazon.awscdk.App;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.assertions.Match;
import software.amazon.awscdk.assertions.Template;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the supervisor's system prompt now that it lives in Bedrock Prompt Management rather
 * than in the agent's source. The wording moved out of {@code SupervisorAgentTest} with it: the
 * agent can no longer be the place that checks what the instructions say, because it no longer
 * holds them.
 */
class SupervisorSystemPromptTest {

  private static Template synthesised() {
    Stack stack = new Stack(new App(), "TestStack");
    new SupervisorSystemPrompt(stack, "SupervisorSystemPrompt");
    return Template.fromStack(stack);
  }

  /**
   * The model only reaches for tools the prompt names, so a tool added to the supervisor's bean
   * set but left out of this text would be dead weight.
   */
  @Test
  void advertisesEveryToolNameTheSubAgentToolsExpose() {
    String template = SupervisorSystemPrompt.getTemplate();

    assertTrue(template.contains("findOrderDetails"), "findOrderDetails is not advertised");
    assertTrue(template.contains("findCustomerPreferences"), "findCustomerPreferences is not advertised");
    assertTrue(template.contains("findProductRecommendations"), "findProductRecommendations is not advertised");
    assertTrue(template.contains("findTroubleshootingGuidance"), "findTroubleshootingGuidance is not advertised");
    assertTrue(template.contains("captureWebPage"), "captureWebPage is not advertised");
  }

  /**
   * The browser tool is the one whose result reaches the customer without passing through the
   * model, so the prompt has to say so. Left out, the model writes an answer offering to take a
   * screenshot that has in fact already been taken and is on the page beside it.
   */
  @Test
  void tellsTheModelTheScreenshotIsAlreadyBeingShown() {
    assertTrue(SupervisorSystemPrompt.getTemplate().contains("shown to the customer beside your answer"));
  }

  /**
   * The sub-agent tools take no customer argument - they resolve the customer from the caller's
   * token - so a prompt that let the model ask for identifying details would stall every
   * delegation behind a question the customer should never see.
   */
  @Test
  void tellsTheModelNotToAskTheCustomerToIdentifyThemselves() {
    assertTrue(SupervisorSystemPrompt.getTemplate().contains("never ask them for their customer id"));
  }

  /**
   * The placeholder and the declared input variable have to agree, and both have to match what
   * the agent substitutes. This is the seam between the two modules.
   */
  @Test
  void leavesTheCustomerAsTheOnlyInputVariable() {
    assertEquals("customer", AgentSystemPrompt.CUSTOMER_VARIABLE);
    assertTrue(SupervisorSystemPrompt.getTemplate().contains("{{customer}}"),
        "the template does not use the variable it declares");

    synthesised().hasResourceProperties("AWS::Bedrock::Prompt", Map.of(
        "Variants", List.of(Match.objectLike(Map.of(
            "TemplateType", "TEXT",
            "TemplateConfiguration", Match.objectLike(Map.of(
                "Text", Match.objectLike(Map.of(
                    "InputVariables", List.of(Map.of("Name", "customer")))))))))));
  }

  /** A single variant, and the default has to name it or Bedrock rejects the prompt. */
  @Test
  void deploysOneVariantAndDefaultsToIt() {
    synthesised().hasResourceProperties("AWS::Bedrock::Prompt", Map.of(
        "DefaultVariant", "supervisor",
        "Variants", List.of(Match.objectLike(Map.of("Name", "supervisor")))));
  }

  /**
   * The version resource is what the runtime is pinned to. CloudFormation only replaces it when
   * its own properties change, so the fingerprint in its description is the only thing that
   * makes an edit to the wording reach a deployed agent.
   */
  @Test
  void mintsAVersionThatChangesWithTheWording() {
    synthesised().hasResourceProperties("AWS::Bedrock::PromptVersion", Map.of(
        "Description", Match.stringLikeRegexp("Snapshot of supervisor system prompt [0-9a-f]{12}")));
  }
}
