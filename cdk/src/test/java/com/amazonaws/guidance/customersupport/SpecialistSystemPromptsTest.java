package com.amazonaws.guidance.customersupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import software.amazon.awscdk.App;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.assertions.Match;
import software.amazon.awscdk.assertions.Template;
import software.constructs.Construct;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Covers the five specialists' system prompts in Bedrock Prompt Management. What each one says is
 * checked here rather than in the agents, which no longer hold the wording.
 */
class SpecialistSystemPromptsTest {

  private static final String ROLE_ARN = "arn:aws:iam::123456789012:role/agent-execution";

  private static final String PLACEHOLDER = "{{customer}}";

  static Stream<Arguments> namingTheCustomer() {
    return Stream.of(
        prompt("order-management", OrderManagementSystemPrompt.getTemplate(),
            stack -> new OrderManagementSystemPrompt(stack, "Prompt")),
        prompt("personalization", PersonalizationSystemPrompt.getTemplate(),
            stack -> new PersonalizationSystemPrompt(stack, "Prompt")),
        prompt("troubleshooting", TroubleshootingSystemPrompt.getTemplate(),
            stack -> new TroubleshootingSystemPrompt(stack, "Prompt")));
  }

  static Stream<Arguments> namingNoCustomer() {
    return Stream.of(
        prompt("product-recommendation", ProductRecommendationSystemPrompt.getTemplate(),
            stack -> new ProductRecommendationSystemPrompt(stack, "Prompt")),
        prompt("browser", BrowserSystemPrompt.getTemplate(),
            stack -> new BrowserSystemPrompt(stack, "Prompt")));
  }

  static Stream<Arguments> all() {
    return Stream.concat(namingTheCustomer(), namingNoCustomer());
  }

  private static Arguments prompt(final String agent, final String template,
      final Function<Construct, AgentSystemPrompt> factory) {
    return arguments(agent, template, factory);
  }

  // --- what is deployed ---------------------------------------------------------------------

  @ParameterizedTest(name = "{0}")
  @MethodSource("all")
  void deploysTheWordingAsTheDefaultTextVariant(final String agent, final String template,
      final Function<Construct, AgentSystemPrompt> factory) {
    synthesised(factory).hasResourceProperties("AWS::Bedrock::Prompt", Map.of(
        "Name", "customer-support-" + agent + "-system-prompt",
        "DefaultVariant", agent,
        "Variants", List.of(Match.objectLike(Map.of(
            "Name", agent,
            "TemplateType", "TEXT",
            "TemplateConfiguration", Map.of("Text", Match.objectLike(Map.of("Text", template))))))));
  }

  /** The fingerprint is the only thing that makes an edited prompt reach a deployed agent. */
  @ParameterizedTest(name = "{0}")
  @MethodSource("all")
  void mintsAVersionThatChangesWithTheWording(final String agent, final String template,
      final Function<Construct, AgentSystemPrompt> factory) {
    synthesised(factory).hasResourceProperties("AWS::Bedrock::PromptVersion", Map.of(
        "Description", Match.stringLikeRegexp("Snapshot of " + agent + " system prompt [0-9a-f]{12}")));
  }

  /** Both ARN forms: a pinned read authorises against the version-qualified one. */
  @ParameterizedTest(name = "{0}")
  @MethodSource("all")
  void letsTheExecutionRoleReadThisPromptAndNoOther(final String agent, final String template,
      final Function<Construct, AgentSystemPrompt> factory) {
    Map<String, Object> arn = Map.of("Fn::GetAtt", List.of(Match.anyValue(), "Arn"));

    synthesised(factory).hasResourceProperties("AWS::IAM::Policy", Map.of(
        "Roles", List.of("agent-execution"),
        "PolicyDocument", Match.objectLike(Map.of("Statement", List.of(Map.of(
            "Effect", "Allow",
            "Action", "bedrock:GetPrompt",
            "Resource", List.of(arn, Map.of("Fn::Join", List.of("", List.of(arn, ":*"))))))))));
  }

  // --- naming the customer ------------------------------------------------------------------

  /** The declared variable and the placeholder both have to match what the agent substitutes. */
  @ParameterizedTest(name = "{0}")
  @MethodSource("namingTheCustomer")
  void leavesTheCustomerAsTheOnlyInputVariable(final String agent, final String template,
      final Function<Construct, AgentSystemPrompt> factory) {
    assertTrue(template.contains(PLACEHOLDER), "the template does not use the variable it declares");
    assertFalse(template.contains("%s"), "a Java format specifier is left in the template");

    synthesised(factory).hasResourceProperties("AWS::Bedrock::Prompt", Map.of(
        "Variants", List.of(Match.objectLike(Map.of(
            "TemplateConfiguration", Map.of("Text", Match.objectLike(Map.of(
                "InputVariables", List.of(Map.of("Name", "customer"))))))))));
  }

  /** These agents substitute nothing, so a variable would reach the model as literal braces. */
  @ParameterizedTest(name = "{0}")
  @MethodSource("namingNoCustomer")
  void declaresNoVariablesWhenTheAgentSubstitutesNone(final String agent, final String template,
      final Function<Construct, AgentSystemPrompt> factory) {
    assertFalse(template.contains("{{"));

    synthesised(factory).hasResourceProperties("AWS::Bedrock::Prompt", Map.of(
        "Variants", List.of(Match.objectLike(Map.of(
            "TemplateConfiguration", Map.of("Text", Match.objectLike(Map.of(
                "InputVariables", Match.absent()))))))));
  }

  /** The second mention stops the model following a customer id quoted in the question. */
  @Test
  void namesTheCustomerTwiceWhereTheQuestionCouldNameAnother() {
    for (String template : List.of(PersonalizationSystemPrompt.getTemplate(),
        TroubleshootingSystemPrompt.getTemplate())) {
      assertEquals(2, template.split("\\{\\{customer}}", -1).length - 1);
      assertTrue(template.contains("You are serving customer '{{customer}}'."));
      assertTrue(template.contains("always use '{{customer}}' for all tool calls"));
    }
  }

  // --- wording the agents depend on ---------------------------------------------------------

  @Test
  void asksForABlendOfSponsoredAndOrganicProducts() {
    assertTrue(ProductRecommendationSystemPrompt.getTemplate()
        .contains("Provide 3 organic products and 2 sponsored products"));
  }

  @Test
  void keepsTheConstraintsThatStopTheModelInventingRepairSteps() {
    String template = TroubleshootingSystemPrompt.getTemplate();

    assertTrue(template.contains("Only use information retrieved from the knowledge base tools"));
    assertTrue(template.contains("NEVER invent troubleshooting steps or product information"));
    assertTrue(template.contains("Use the kb_query tools to search for relevant troubleshooting information"));
  }

  /** The screenshot tool is the only one whose output reaches the caller as an image. */
  @Test
  void tellsTheBrowserAgentToScreenshotTheAddress() {
    String template = BrowserSystemPrompt.getTemplate();

    assertTrue(template.contains("Call takeScreenshot with that address"));
    assertTrue(template.contains("NEVER describe a page you have not loaded"));
  }

  private static Template synthesised(final Function<Construct, AgentSystemPrompt> factory) {
    Stack stack = new Stack(new App(), "TestStack");
    factory.apply(stack).grantRead(ROLE_ARN);
    return Template.fromStack(stack);
  }
}
