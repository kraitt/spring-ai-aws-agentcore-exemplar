package com.amazonaws.guidance.customersupport;

import io.github.cdklabs.cdknag.NagPackSuppression;
import io.github.cdklabs.cdknag.NagSuppressions;
import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.CustomResource;
import software.amazon.awscdk.Names;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.services.bedrockagentcore.CfnRuntime;
import software.amazon.awscdk.services.ecr.assets.DockerImageAsset;
import software.amazon.awscdk.services.iam.ArnPrincipal;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.ManagedPolicy;
import software.amazon.awscdk.services.iam.Policy;
import software.amazon.awscdk.services.iam.PolicyDocument;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.amazon.awscdk.services.iam.Role;
import software.amazon.awscdk.services.iam.ServicePrincipal;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.Permission;
import software.amazon.awscdk.services.ssm.ParameterTier;
import software.amazon.awscdk.services.ssm.StringParameter;
import software.constructs.Construct;

import java.util.List;
import java.util.Map;

public class TroubleshootingAgentStack extends Stack {

  private static final String KB_QUERY_LAMBDA_DIR =
      "../gateways/troubleshooting-gateway/lambdas/kb-query-lambda";

  private static final String KB_QUERY_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.troubleshooting.kbquery.KbQueryHandler"
          + "::handleRequest";

  public TroubleshootingAgentStack(final Construct scope, final String id, final AgentStackProps props) {
    super(scope, id, props);

    // Build and push container image
    DockerImageAsset troubleshootingAgentImage =
        AgentImage.builder(this, "TroubleshootingAgentImage", "../agents/troubleshooting-agent")
            .build();

    // KB Query Lambda (Java)
    Function kbQueryLambda = ToolLambda.create(this, "KbQueryLambda", KB_QUERY_LAMBDA_DIR,
        KB_QUERY_LAMBDA_HANDLER, "kb-query-lambda.jar");
    kbQueryLambda.addEnvironment("KNOWLEDGE_BASE_ID", props.getKnowledgeBaseId());

    // Add Bedrock permissions to kb-query Lambda
    kbQueryLambda.addToRolePolicy(PolicyStatement.Builder.create()
        .effect(Effect.ALLOW)
        .actions(List.of(
            "bedrock:GetKnowledgeBase",
            "bedrock:Retrieve"))
        .resources(List.of("arn:aws:bedrock:" + getRegion() + ":" + getAccount() + ":knowledge-base/"
            + props.getKnowledgeBaseId()))
        .build());

    // Add permission for Gateway to invoke KB Query Lambda
    kbQueryLambda.addPermission("GatewayInvokePermission", Permission.builder()
        .principal(new ArnPrincipal(props.getExecutionRoleArn()))
        .action("lambda:InvokeFunction")
        .build());

    // Gateway Custom Resource Provider
    Role gatewayProviderRole = Role.Builder.create(this, "GatewayProviderRole")
        .assumedBy(new ServicePrincipal("lambda.amazonaws.com"))
        .managedPolicies(List.of(
            ManagedPolicy.fromAwsManagedPolicyName("service-role/AWSLambdaBasicExecutionRole")))
        .inlinePolicies(Map.of("BedrockAgentCorePolicy", PolicyDocument.Builder.create()
            .statements(List.of(
                PolicyStatement.Builder.create()
                    .effect(Effect.ALLOW)
                    .actions(List.of("bedrock-agentcore:*"))
                    .resources(List.of("*"))
                    .build(),
                PolicyStatement.Builder.create()
                    .effect(Effect.ALLOW)
                    .actions(List.of("iam:PassRole"))
                    .resources(List.of(props.getExecutionRoleArn()))
                    .build()))
            .build()))
        .build();

    // Gateway custom resource provider (shared Java module)
    Function gatewayProvider = GatewayProvider.function(this, "GatewayProvider", gatewayProviderRole);

    // Load tool schema
    String kbQueryToolSchema =
        Json.readFile("../gateways/troubleshooting-gateway/lambdas/kb-query-lambda/src/resources/schemas/kb-query-tools.json");

    // Gateway Custom Resource with kb-query target
    CustomResource gatewayResource = CustomResource.Builder.create(this, "TroubleshootingGateway")
        .serviceToken(gatewayProvider.getFunctionArn())
        .properties(Json.map(
            "Version", "1.1",
            "GatewayName", "troubleshooting-gateway-" + Names.uniqueId(this),
            "GatewayDescription", "Gateway for Troubleshooting Agent tools",
            // The gateway and its policy engine are made by SDK calls, so the app's tag aspect
            // never reaches them and the provider tags them from here. See StackTag.
            "Tags", StackTag.property(this),
            "GatewayRoleArn", props.getExecutionRoleArn(),
            "CognitoDiscoveryUrl", props.getCognitoDiscoveryUrl(),
            "CognitoClientId", props.getCognitoClientId(),
            "Targets", Json.stringify(List.of(Json.map(
                "name", "kb-query",
                "lambdaArn", kbQueryLambda.getFunctionArn(),
                "toolSchema", kbQueryToolSchema)))))
        .build();

    // Ensure Gateway creation waits for Lambda
    gatewayResource.getNode().addDependency(kbQueryLambda);

    // Gateway application logs and service spans are discarded unless a delivery is
    // configured for them. Without this the trace jumps straight from the agent to the tool
    // result with nothing explaining the gateway hop in between.
    ObservabilityDelivery.forGateway(this, "GatewayObservability",
        gatewayResource.getAttString("GatewayId"), "troubleshooting-gateway");

    // The agent's system prompt, deployed to Bedrock Prompt Management rather than baked into
    // the agent image.
    TroubleshootingSystemPrompt systemPrompt =
        new TroubleshootingSystemPrompt(this, "TroubleshootingSystemPrompt");
    Policy promptAccess = systemPrompt.grantRead(props.getExecutionRoleArn());

    // AgentCore Runtime
    CfnRuntime runtime = CfnRuntime.Builder.create(this, "TroubleshootingAgentRuntime")
        .agentRuntimeName("cust_support_" + Names.uniqueId(this).substring(0, 20))
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri(troubleshootingAgentImage.getImageUri())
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
        .description("Customer Support Troubleshooting Agent Runtime")
        // AGENTCORE_MEMORY_MEMORYID is the name Spring AI's AgentCore short term memory
        // autoconfiguration binds agentcore.memory.memory-id from; it is what tells the agent
        // which memory to keep the customer's troubleshooting session in.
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
            Map.entry("GATEWAY_ID", gatewayResource.getAttString("GatewayId")),
            Map.entry("AGENTCORE_MEMORY_MEMORYID", props.getMemoryId()),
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
        .description("Runtime ID for Troubleshooting Agent")
        .tier(ParameterTier.STANDARD)
        .build();

    // Outputs
    CfnOutput.Builder.create(this, "TroubleshootingAgentRuntimeArn")
        .value(runtime.getAttrAgentRuntimeArn())
        .description("ARN of the Troubleshooting Agent Runtime")
        .exportName("TroubleshootingAgentStack-TroubleshootingRuntimeArn")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingAgentRuntimeId")
        .value(runtime.getAttrAgentRuntimeId())
        .description("Runtime ID of the Troubleshooting Agent")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingSystemPromptArn")
        .value(systemPrompt.getPromptArn())
        .description("ARN of the troubleshooting agent's system prompt in Bedrock Prompt Management")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingSystemPromptVersion")
        .value(systemPrompt.getPromptVersion())
        .description("Pinned version of the troubleshooting agent's system prompt")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingAgentImageUri")
        .value(troubleshootingAgentImage.getImageUri())
        .description("Container image URI for Troubleshooting Agent")
        .build();

    CfnOutput.Builder.create(this, "GatewayId")
        .value(gatewayResource.getAttString("GatewayId"))
        .description("ID of the Troubleshooting Agent Gateway")
        .build();

    CfnOutput.Builder.create(this, "KbQueryLambdaArn")
        .value(kbQueryLambda.getFunctionArn())
        .description("ARN of the KB Query Lambda")
        .build();

    // Granular CDK-nag suppressions following established pattern
    // Lambda service role managed policy (Category 2: Standard AWS Patterns)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/TroubleshootingAgentStack/KbQueryLambda/ServiceRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("Lambda functions require AWSLambdaBasicExecutionRole for CloudWatch logging")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider managed policy (Category 1: CDK Deployment Infrastructure)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/TroubleshootingAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK custom resource provider requires AWSLambdaBasicExecutionRole for CloudFormation"
                + " integration")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider wildcard permissions (Category 1: CDK Deployment Infrastructure)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/TroubleshootingAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("CDK custom resource provider requires broad AgentCore permissions to create gateway"
                + " resources during deployment")
            .appliesTo(List.of("Action::bedrock-agentcore:*", "Resource::*"))
            .build()));

    // Lambda runtime suppressions
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/TroubleshootingAgentStack/KbQueryLambda/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("Lambda runtime version is explicitly set to the Java 25 managed runtime")
            .build()));
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/TroubleshootingAgentStack/GatewayProvider/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("Lambda runtime version is explicitly set to the Java 25 managed runtime")
            .build()));
  }
}
