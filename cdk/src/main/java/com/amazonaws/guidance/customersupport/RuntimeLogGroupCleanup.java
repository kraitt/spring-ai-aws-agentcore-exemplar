package com.amazonaws.guidance.customersupport;

import io.github.cdklabs.cdknag.NagPackSuppression;
import io.github.cdklabs.cdknag.NagSuppressions;
import software.amazon.awscdk.Aws;
import software.amazon.awscdk.CustomResource;
import software.amazon.awscdk.Duration;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.Runtime;
import software.constructs.Construct;

import java.util.List;

/**
 * Deletes the log groups of one AgentCore Runtime when its stack is deleted.
 *
 * <p>The group is named {@code <runtime name>-<generated suffix>-<endpoint>}. This resource has
 * to exist before the runtime does - see {@link LogGroupCleanup} - so it cannot be given the
 * generated id, and finds the groups by the runtime name instead. A runtime name cannot contain
 * a hyphen, so the prefix up to and including the first one matches that runtime and no other.
 */
final class RuntimeLogGroupCleanup extends Construct {

  private static final String LOG_GROUP_ROOT = "/aws/bedrock-agentcore/runtimes/";

  /**
   * Inline Python rather than another Java module: it needs only the SDK and the {@code
   * cfnresponse} module that Lambda supplies to inline code, so there is nothing to bundle.
   */
  private static final String HANDLER = """
      import boto3
      import cfnresponse

      logs = boto3.client("logs")


      def handler(event, context):
          prefix = event["ResourceProperties"]["LogGroupPrefix"]
          try:
              if event["RequestType"] == "Delete":
                  delete_log_groups(prefix)
              cfnresponse.send(event, context, cfnresponse.SUCCESS, {}, prefix)
          except Exception as e:
              print(f"Failed to clean up {prefix}: {e}")
              cfnresponse.send(event, context, cfnresponse.FAILED, {}, prefix, reason=str(e))


      def delete_log_groups(prefix):
          pages = logs.get_paginator("describe_log_groups").paginate(logGroupNamePrefix=prefix)
          names = [group["logGroupName"] for page in pages for group in page["logGroups"]]
          for name in names:
              print(f"Deleting {name}")
              try:
                  logs.delete_log_group(logGroupName=name)
              except logs.exceptions.ResourceNotFoundException:
                  pass
      """;

  RuntimeLogGroupCleanup(final Construct scope, final String id, final String runtimeName) {
    super(scope, id);

    String prefix = LOG_GROUP_ROOT + runtimeName + "-";

    Function function = Function.Builder.create(this, "Function")
        .runtime(Runtime.PYTHON_3_13)
        .handler("index.handler")
        .code(Code.fromInline(HANDLER))
        .timeout(Duration.minutes(1))
        .initialPolicy(List.of(
            PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("logs:DescribeLogGroups"))
                .resources(List.of("*"))
                .build(),
            PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("logs:DeleteLogGroup"))
                .resources(List.of("arn:" + Aws.PARTITION + ":logs:" + Aws.REGION + ":"
                    + Aws.ACCOUNT_ID + ":log-group:" + prefix + "*"))
                .build()))
        .build();

    CustomResource cleanup = CustomResource.Builder.create(this, "Resource")
        .serviceToken(function.getFunctionArn())
        .properties(Json.map("LogGroupPrefix", prefix))
        .build();
    // Holds the function's permissions in place until the delete call has been made
    cleanup.getNode().addDependency(function);

    NagSuppressions.addResourceSuppressions(function, List.of(
        NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("Lambda functions require AWSLambdaBasicExecutionRole for CloudWatch logging")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build(),
        NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("DescribeLogGroups is a list call, and the log groups to delete carry a suffix"
                + " AgentCore generates; deletion is scoped to this one runtime's groups")
            .appliesTo(List.of("Resource::*",
                "Resource::arn:<AWS::Partition>:logs:<AWS::Region>:<AWS::AccountId>:log-group:"
                    + prefix + "*"))
            .build(),
        NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("Lambda runtime version is explicitly set to a supported Python runtime")
            .build()), true);
  }
}
