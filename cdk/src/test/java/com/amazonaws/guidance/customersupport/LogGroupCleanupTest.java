package com.amazonaws.guidance.customersupport;

import org.junit.jupiter.api.Test;
import software.amazon.awscdk.App;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.assertions.Template;
import software.amazon.awscdk.services.bedrockagentcore.CfnRuntime;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.s3.Bucket;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Covers the log groups that Lambda and AgentCore would otherwise create and leave behind. */
class LogGroupCleanupTest {

  private static Template synthesised() {
    App app = new App();
    Stack stack = new Stack(app, "TestStack");
    Function.Builder.create(stack, "Tool")
        .runtime(Runtime.PYTHON_3_13)
        .handler("index.handler")
        .code(Code.fromInline("def handler(event, context): pass"))
        .build();
    // Brings in a CDK-generated function that offers no log group setting of its own
    Bucket.Builder.create(stack, "Bucket")
        .removalPolicy(RemovalPolicy.DESTROY)
        .autoDeleteObjects(true)
        .build();
    CfnRuntime.Builder.create(stack, "AgentRuntime")
        .agentRuntimeName("cust_support_test")
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri("example")
                .build())
            .build())
        .roleArn("arn:aws:iam::111111111111:role/example")
        .networkConfiguration(CfnRuntime.NetworkConfigurationProperty.builder()
            .networkMode("PUBLIC")
            .build())
        .build();
    LogGroupCleanup.applyTo(app);
    return Template.fromStack(stack);
  }

  @Test
  @SuppressWarnings("unchecked")
  void givesEveryFunctionALogGroupThatIsDeletedWithTheStack() {
    Template template = synthesised();
    Map<String, Map<String, Object>> functions = template.findResources("AWS::Lambda::Function");
    Map<String, Map<String, Object>> logGroups = template.findResources("AWS::Logs::LogGroup");

    assertEquals(3, functions.size(), "the tool, the bucket emptier and the runtime cleanup");
    functions.forEach((id, function) -> {
      Map<String, Object> properties = (Map<String, Object>) function.get("Properties");
      Map<String, Object> logging = (Map<String, Object>) properties.get("LoggingConfig");
      String logGroupId = ((Map<String, String>) logging.get("LogGroup")).get("Ref");
      assertEquals("Delete", logGroups.get(logGroupId).get("DeletionPolicy"), id);
    });
  }

  /** Deletion runs in reverse, so depending on the cleanup is what makes it run afterwards. */
  @Test
  @SuppressWarnings("unchecked")
  void deletesARuntimesLogGroupsOnlyOnceTheRuntimeIsGone() {
    Template template = synthesised();
    Map<String, Map<String, Object>> cleanups = template.findResources(
        "AWS::CloudFormation::CustomResource", Map.of("Properties", Map.of(
            "LogGroupPrefix", "/aws/bedrock-agentcore/runtimes/cust_support_test-")));
    assertEquals(1, cleanups.size());

    Map<String, Object> runtime =
        template.findResources("AWS::BedrockAgentCore::Runtime").values().iterator().next();
    assertTrue(((List<String>) runtime.get("DependsOn"))
        .containsAll(cleanups.keySet()));
  }
}
