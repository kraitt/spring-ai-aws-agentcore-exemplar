package com.amazonaws.guidance.customersupport;

import software.constructs.Construct;

/**
 * The {@code application} tag every resource in this app carries.
 *
 * <p>{@code Tags.of(app)} covers almost all of it: the aspect walks the tree and fills in the
 * {@code Tags} property of each resource CloudFormation owns a taggable type for, so an
 * {@code AWS::BedrockAgentCore::Runtime} built from {@code CfnRuntime} is tagged without anything
 * being asked of it here.
 *
 * <p>The AgentCore gateways and their policy engines are the exception. They are made by SDK
 * calls inside the gateway custom resource provider, and all CloudFormation sees standing in for
 * them is an opaque {@code AWS::CloudFormation::CustomResource} - which has no tags, and could
 * not usefully have them, since one custom resource stands for a gateway plus an engine plus its
 * policies. Those stacks pass {@link #property} instead, and the provider tags the two resources
 * itself. See {@code GatewayProviderHandler.tags}.
 */
final class StackTag {

  static final String KEY = "application";
  static final String DEFAULT_VALUE = "spring-ai-aws-agentcore-exemplar";

  private StackTag() {
  }

  /**
   * Reads the value for the tag from the CDK context, so it can be set per deployment with
   * {@code cdk deploy -c application=<value>}. Falls back to the repository name when the context
   * key is absent or blank.
   */
  static String value(final Construct scope) {
    Object value = scope.getNode().tryGetContext(KEY);
    if (value == null || value.toString().isBlank()) {
      return DEFAULT_VALUE;
    }
    return value.toString();
  }

  /**
   * The tag as the gateway custom resource takes it: a JSON object in a resource property, read
   * back by the provider Lambda.
   *
   * <p>Resolved from the context the same way as the aspect's value, so a deployment cannot end
   * up with its gateways tagged differently from everything around them.
   */
  static String property(final Construct scope) {
    return Json.stringify(Json.map(KEY, value(scope)));
  }
}
