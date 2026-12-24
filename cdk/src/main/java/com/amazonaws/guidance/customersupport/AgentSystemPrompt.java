package com.amazonaws.guidance.customersupport;

import io.github.cdklabs.cdknag.NagPackSuppression;
import io.github.cdklabs.cdknag.NagSuppressions;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.services.bedrock.CfnPrompt;
import software.amazon.awscdk.services.bedrock.CfnPromptVersion;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.Policy;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.amazon.awscdk.services.iam.Role;
import software.constructs.Construct;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * One agent's system prompt, held in Bedrock Prompt Management rather than in the agent's own
 * source. Each agent has a subclass that holds its wording and nothing else.
 *
 * <p>
 * Keeping it here makes the instructions a deployed, versioned resource: the wording can be
 * read and rehearsed in the Bedrock console without a container rebuild, every edit mints an
 * immutable version, and the runtime is pinned to the version its stack deployed. The agent
 * retrieves it with {@code bedrock:GetPrompt} at startup, using the id and version this
 * construct hands to the runtime as environment variables.
 *
 * <p>
 * A prompt belongs to the stack that owns its runtime. Declaring them all in the main stack and
 * passing the versions across would put each version behind a CloudFormation export, and an
 * edited prompt replaces its version - which CloudFormation refuses while another stack imports
 * the old value.
 */
abstract class AgentSystemPrompt extends Construct {

  /**
   * The variable a template leaves for the customer the request was authenticated as.
   *
   * <p>
   * Prompt Management only substitutes variables for callers that invoke a prompt by ARN; the
   * agents retrieve the text and run their own model call, so the placeholder syntax is a
   * contract shared with {@code BedrockSystemPromptTemplate} in each agent that names its
   * customer - change one and the others have to follow.
   */
  static final String CUSTOMER_VARIABLE = "customer";

  private final CfnPrompt prompt;
  private final CfnPromptVersion version;

  /**
   * @param agent the agent's name as it appears in the prompt's name, such as
   * {@code order-management}; also names the prompt's single variant
   * @param template the wording
   * @param inputVariables the variables the wording uses, empty when it has none
   */
  AgentSystemPrompt(final Construct scope, final String id, final String agent,
      final String template, final List<String> inputVariables) {
    super(scope, id);

    var text = CfnPrompt.TextPromptTemplateConfigurationProperty.builder().text(template);
    if (!inputVariables.isEmpty()) {
      text.inputVariables(inputVariables.stream()
          .map(name -> CfnPrompt.PromptInputVariableProperty.builder().name(name).build())
          .toList());
    }

    // No modelId or inferenceConfiguration: the agent retrieves this template as text and
    // makes its own Converse call, so the model and its options stay where they already live,
    // in the agent's application.yaml. Setting them here would be a second place to keep the
    // model choice honest.
    this.prompt = CfnPrompt.Builder.create(this, "Resource")
        .name("customer-support-" + agent + "-system-prompt")
        .description("System prompt for the customer support " + agent + " agent, retrieved at"
            + " startup by the agent runtime")
        .defaultVariant(agent)
        .variants(List.of(CfnPrompt.PromptVariantProperty.builder()
            .name(agent)
            .templateType("TEXT")
            .templateConfiguration(CfnPrompt.PromptTemplateConfigurationProperty.builder()
                .text(text.build())
                .build())
            .build()))
        .build();

    // A prompt version is an immutable snapshot, and CloudFormation only replaces the version
    // resource when the version resource's own properties change - editing the template would
    // otherwise leave the runtime pinned to a stale snapshot. Folding a fingerprint of the
    // template into the description makes any edit to the wording mint a new version, which the
    // runtime then picks up. Same reasoning as CustomerSupportGuardrail.
    this.version = CfnPromptVersion.Builder.create(this, "Version")
        .promptArn(prompt.getAttrArn())
        .description("Snapshot of " + agent + " system prompt " + fingerprint(template))
        .build();
  }

  /** Prompt id, passed to Bedrock as the prompt identifier on {@code GetPrompt}. */
  String getPromptId() {
    return prompt.getAttrId();
  }

  /** Prompt ARN, for scoping {@code bedrock:GetPrompt} in the execution role. */
  String getPromptArn() {
    return prompt.getAttrArn();
  }

  /** The pinned numeric version, rather than {@code DRAFT}. */
  String getPromptVersion() {
    return version.getAttrVersion();
  }

  /**
   * Lets a role declared in another stack read this prompt, and no other.
   *
   * <p>
   * The execution role is shared and lives in {@code CustomerSupportAssistantStack}, which
   * deploys before the agent stacks and so cannot name their prompts. Attaching the permission
   * from here keeps it scoped to the one ARN instead of widening the role to every prompt in the
   * account.
   *
   * @return the policy, for the runtime to depend on: the agent reads its prompt at startup and
   * does not start without it
   */
  Policy grantRead(final String executionRoleArn) {
    Policy policy = Policy.Builder.create(this, "ReadAccess")
        .roles(List.of(Role.fromRoleArn(this, "ExecutionRole", executionRoleArn)))
        .statements(List.of(PolicyStatement.Builder.create()
            .effect(Effect.ALLOW)
            .actions(List.of("bedrock:GetPrompt"))
            // Both forms: the prompt's own ARN is what a DRAFT read authorises against, while
            // reading a pinned version authorises against the version-qualified ARN,
            // arn:...:prompt/ID:1.
            .resources(List.of(getPromptArn(), getPromptArn() + ":*"))
            .build()))
        .build();

    NagSuppressions.addResourceSuppressions(policy, List.of(NagPackSuppression.builder()
        .id("AwsSolutions-IAM5")
        .reason("Versions of one prompt, not any prompt: the wildcard is the version suffix on"
            + " that prompt's own ARN. Pinning it to the deployed version would leave a container"
            + " that restarts mid-deployment reading a version it may no longer be allowed to read")
        .appliesTo(List.of("Resource::<" + Stack.of(this).getLogicalId(prompt) + ".Arn>:*"))
        .build()), true);
    return policy;
  }

  /**
   * Short digest of the template text. Only the wording is hashed, so reindenting the Java
   * around it leaves the fingerprint - and therefore the deployed version - untouched.
   */
  private static String fingerprint(final String template) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(template.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest).substring(0, 12);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required to be available", e);
    }
  }
}
