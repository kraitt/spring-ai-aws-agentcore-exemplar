package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.Names;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.services.bedrockagentcore.CfnRuntime;
import software.amazon.awscdk.services.ecr.assets.DockerImageAsset;
import software.amazon.awscdk.services.iam.Policy;
import software.amazon.awscdk.services.ssm.ParameterTier;
import software.amazon.awscdk.services.ssm.StringParameter;
import software.constructs.Construct;

import java.util.List;
import java.util.Map;

/**
 * The browser agent's runtime.
 *
 * <p>
 * The thinnest of the agent stacks, because this agent has no Gateway. Its tools come from the
 * AgentCore Browser built-in rather than from Lambdas fronted by a Gateway, so there is no tool
 * Lambda to deploy, no gateway custom resource to create and no gateway observability delivery
 * to configure. What the runtime needs to reach the browser is IAM, and that lives on the
 * shared execution role in {@link CustomerSupportAssistantStack} alongside every other
 * permission the agents share.
 */
public class BrowserAgentStack extends Stack {

  public BrowserAgentStack(final Construct scope, final String id, final AgentStackProps props) {
    super(scope, id, props);

    DockerImageAsset browserAgentImage =
        AgentImage.builder(this, "BrowserAgentImage", "../agents/browser-agent").build();

    // A top-level stack's unique id is its own construct id, and "BrowserAgentStack" is 17
    // characters where every other agent stack's name is over 20. The fixed substring(0, 20)
    // the others take would throw here before CloudFormation ever saw the template, so the
    // bound is clamped. The name still has to match [a-zA-Z][a-zA-Z0-9_]{0,47}, which
    // "cust_support_" plus at most 20 alphanumeric characters does.
    String uniqueId = Names.uniqueId(this);
    String runtimeSuffix = uniqueId.substring(0, Math.min(20, uniqueId.length()));

    // The agent's system prompt, deployed to Bedrock Prompt Management rather than baked into
    // the agent image.
    BrowserSystemPrompt systemPrompt = new BrowserSystemPrompt(this, "BrowserSystemPrompt");
    Policy promptAccess = systemPrompt.grantRead(props.getExecutionRoleArn());

    // AgentCore Runtime
    CfnRuntime runtime = CfnRuntime.Builder.create(this, "BrowserAgentRuntime")
        .agentRuntimeName("cust_support_" + runtimeSuffix)
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri(browserAgentImage.getImageUri())
                .build())
            .build())
        .roleArn(props.getExecutionRoleArn())
        .networkConfiguration(CfnRuntime.NetworkConfigurationProperty.builder()
            .networkMode("PUBLIC")
            .build())
        .authorizerConfiguration(CfnRuntime.AuthorizerConfigurationProperty.builder()
            .customJwtAuthorizer(CfnRuntime.CustomJWTAuthorizerConfigurationProperty.builder()
                .discoveryUrl(props.getCognitoDiscoveryUrl())
                .allowedClients(List.of(props.getCognitoClientId()))
                .build())
            .build())
        .requestHeaderConfiguration(CfnRuntime.RequestHeaderConfigurationProperty.builder()
            .requestHeaderAllowlist(List.of("Authorization"))
            .build())
        .description("Customer Support Browser Agent Runtime")
        .environmentVariables(Json.ordered(
            // Observability. AgentCore injects the OTLP endpoint and the CloudWatch routing
            // headers into the container; application.yaml maps those onto Spring Boot's own
            // OpenTelemetry properties. UNIFIED_TRACES_DESTINATION_ENABLED keeps this agent's
            // spans in its own log group beside its logs, and has to be a literal because the
            // log group name contains the runtime id - referencing an attribute of this
            // runtime from its own properties is a circular reference CloudFormation rejects.
            Map.entry("AGENT_OBSERVABILITY_ENABLED", "true"),
            Map.entry("UNIFIED_TRACES_DESTINATION_ENABLED", "true"),
            Map.entry("LOG_LEVEL", "INFO"),
            // No GATEWAY_ID and no AGENTCORE_MEMORY_MEMORYID: this agent has neither. The
            // browser it uses is the AWS-managed built-in, named here rather than left to the
            // library's default so that pointing this runtime at a custom browser - one with
            // session recording, or its own network configuration - is a stack change rather
            // than a code change.
            Map.entry("AGENTCORE_BROWSER_IDENTIFIER", "aws.browser.v1"),
            // Guardrail applied to every model call made by this runtime. CloudFormation reads
            // both parameters on every deploy, which is how an edited guardrail gets here.
            Map.entry("BEDROCK_GUARDRAIL_ID", StringParameter.valueForStringParameter(
                this, props.getGuardrailIdParameterName())),
            Map.entry("BEDROCK_GUARDRAIL_VERSION", StringParameter.valueForStringParameter(
                this, props.getGuardrailVersionParameterName())),
            // The model this runtime invokes; see BedrockModels for how to override it.
            Map.entry("BEDROCK_MODEL_ID", BedrockModels.agentModelId()),
            // System prompt this runtime retrieves from Bedrock Prompt Management at startup.
            // The version is the pinned snapshot rather than DRAFT, so a prompt edited in the
            // console does not change what a deployed runtime says until the stack redeploys.
            Map.entry("BEDROCK_PROMPT_ID", systemPrompt.getPromptId()),
            Map.entry("BEDROCK_PROMPT_VERSION", systemPrompt.getPromptVersion())))
        .build();

    // The agent reads its prompt at startup and does not start without it, so the permission
    // has to be in place first.
    runtime.getNode().addDependency(promptAccess);

    // Write runtime ID to SSM for supervisor discovery
    StringParameter.Builder.create(this, "RuntimeIdParameter")
        .parameterName(props.getRuntimeIdParameterName())
        .stringValue(runtime.getAttrAgentRuntimeId())
        .description("Runtime ID for Browser Agent")
        .tier(ParameterTier.STANDARD)
        .build();

    // Outputs
    CfnOutput.Builder.create(this, "BrowserAgentRuntimeArn")
        .value(runtime.getAttrAgentRuntimeArn())
        .description("ARN of the Browser Agent Runtime")
        .exportName("BrowserAgentStack-BrowserRuntimeArn")
        .build();

    CfnOutput.Builder.create(this, "BrowserAgentRuntimeId")
        .value(runtime.getAttrAgentRuntimeId())
        .description("Runtime ID of the Browser Agent")
        .build();

    CfnOutput.Builder.create(this, "BrowserSystemPromptArn")
        .value(systemPrompt.getPromptArn())
        .description("ARN of the browser agent's system prompt in Bedrock Prompt Management")
        .build();

    CfnOutput.Builder.create(this, "BrowserSystemPromptVersion")
        .value(systemPrompt.getPromptVersion())
        .description("Pinned version of the browser agent's system prompt")
        .build();

    CfnOutput.Builder.create(this, "BrowserAgentImageUri")
        .value(browserAgentImage.getImageUri())
        .description("Container image URI for Browser Agent")
        .build();

    // No CDK-nag suppressions here. The other agent stacks need them for their gateway provider
    // Lambda and their tool Lambdas; this stack creates neither. The runtime's permissions are
    // on the shared execution role, suppressed where it is declared in
    // CustomerSupportAssistantStack, except for reading its prompt, suppressed in
    // AgentSystemPrompt.
  }
}
