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

public class PersonalizationAgentStack extends Stack {

  private static final String CUSTOMER_DATABASE_LAMBDA_DIR =
      "../gateways/personalization-gateway/lambdas/customer-database-lambda";

  private static final String CUSTOMER_DATABASE_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.personalization.customerdatabase"
          + ".CustomerDatabaseHandler::handleRequest";

  private static final String BROWSING_KB_LAMBDA_DIR =
      "../gateways/personalization-gateway/lambdas/browsing-kb-lambda";

  private static final String BROWSING_KB_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.personalization.browsingkb.BrowsingKbHandler"
          + "::handleRequest";

  public PersonalizationAgentStack(final Construct scope, final String id, final AgentStackProps props) {
    super(scope, id, props);

    // Build and push container image
    DockerImageAsset personalizationAgentImage =
        AgentImage.builder(this, "PersonalizationAgentImage", "../agents/personalization-agent")
            .build();

    // Customer Database Lambda (Java)
    Function customerDbLambda = ToolLambda.create(this, "CustomerDatabaseLambda",
        CUSTOMER_DATABASE_LAMBDA_DIR, CUSTOMER_DATABASE_LAMBDA_HANDLER,
        "customer-database-lambda.jar");

    // Browsing Knowledge Base Lambda (Java)
    Function browsingKbLambda = ToolLambda.create(this, "BrowsingKbLambda", BROWSING_KB_LAMBDA_DIR,
        BROWSING_KB_LAMBDA_HANDLER, "browsing-kb-lambda.jar");
    browsingKbLambda.addEnvironment("KNOWLEDGE_BASE_ID", props.getKnowledgeBaseId());

    // Add Bedrock permissions to browsing-kb Lambda
    browsingKbLambda.addToRolePolicy(PolicyStatement.Builder.create()
        .effect(Effect.ALLOW)
        .actions(List.of(
            "bedrock:GetKnowledgeBase",
            "bedrock:Retrieve"))
        .resources(List.of("arn:aws:bedrock:" + getRegion() + ":" + getAccount() + ":knowledge-base/"
            + props.getKnowledgeBaseId()))
        .build());

    // Add permission for Gateway to invoke Customer Database Lambda
    customerDbLambda.addPermission("GatewayInvokePermission", Permission.builder()
        .principal(new ArnPrincipal(props.getExecutionRoleArn()))
        .action("lambda:InvokeFunction")
        .build());

    // Add permission for Gateway to invoke Browsing KB Lambda
    browsingKbLambda.addPermission("GatewayInvokePermission", Permission.builder()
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

    // Load tool schemas
    String customerDbToolSchema = Json.readFile(
        "../gateways/personalization-gateway/lambdas/customer-database-lambda/src/main/resources/schemas/customer-database-tools.json");

    String browsingKbToolSchema = Json.readFile(
        "../gateways/personalization-gateway/lambdas/browsing-kb-lambda/src/main/resources/schemas/browsing-kb-tools.json");

    // Single Gateway Custom Resource with multiple targets
    CustomResource gatewayResource = CustomResource.Builder.create(this, "PersonalizationGateway")
        .serviceToken(gatewayProvider.getFunctionArn())
        .properties(Json.map(
            "Version", "1.1", // Force update to trigger debug logging
            "GatewayName", "personalization-gateway-" + Names.uniqueId(this),
            "GatewayDescription", "Gateway for Personalization Agent tools - debug v2",
            // The gateway and its policy engine are made by SDK calls, so the app's tag aspect
            // never reaches them and the provider tags them from here. See StackTag.
            "Tags", StackTag.property(this),
            "GatewayRoleArn", props.getExecutionRoleArn(),
            "CognitoDiscoveryUrl", props.getCognitoDiscoveryUrl(),
            "CognitoClientId", props.getCognitoClientId(),
            "Targets", Json.stringify(List.of(
                Json.map(
                    "name", "customer-database",
                    "lambdaArn", customerDbLambda.getFunctionArn(),
                    "toolSchema", customerDbToolSchema),
                Json.map(
                    "name", "browsing-kb",
                    "lambdaArn", browsingKbLambda.getFunctionArn(),
                    "toolSchema", browsingKbToolSchema)))))
        .build();

    // Ensure Gateway creation waits for Lambdas
    gatewayResource.getNode().addDependency(customerDbLambda);
    gatewayResource.getNode().addDependency(browsingKbLambda);

    // Gateway application logs and service spans are discarded unless a delivery is
    // configured for them. Without this the trace jumps straight from the agent to the tool
    // result with nothing explaining the gateway hop in between.
    ObservabilityDelivery.forGateway(this, "GatewayObservability",
        gatewayResource.getAttString("GatewayId"), "personalization-gateway");

    // The agent's system prompt, deployed to Bedrock Prompt Management rather than baked into
    // the agent image.
    PersonalizationSystemPrompt systemPrompt =
        new PersonalizationSystemPrompt(this, "PersonalizationSystemPrompt");
    Policy promptAccess = systemPrompt.grantRead(props.getExecutionRoleArn());

    // AgentCore Runtime
    CfnRuntime runtime = CfnRuntime.Builder.create(this, "PersonalizationAgentRuntime")
        .agentRuntimeName("cust_support_" + Names.uniqueId(this).substring(0, 20))
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri(personalizationAgentImage.getImageUri())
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
        .description("Customer Support Personalization Agent Runtime")
        // Read by the Spring Boot agent: LOG_LEVEL sets the root logger and GATEWAY_ID the
        // MCP host it opens a session to per request.
        //
        // AGENTCORE_MEMORY_MEMORYID is the Spring relaxed binding of
        // agentcore.memory.memory-id, which switches on AgentCore short term memory. It is
        // named for the property rather than kept as MEMORY_ID so the agent can leave the
        // property undeclared: the memory autoconfiguration treats a declared-but-empty id as
        // present and then fails to start, so the property has to be absent when there is no
        // memory to point at.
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
        .description("Runtime ID for Personalization Agent")
        .tier(ParameterTier.STANDARD)
        .build();

    // Outputs
    CfnOutput.Builder.create(this, "PersonalizationAgentRuntimeArn")
        .value(runtime.getAttrAgentRuntimeArn())
        .description("ARN of the Personalization Agent Runtime")
        .exportName("PersonalizationAgentStack-PersonalizationRuntimeArn")
        .build();

    CfnOutput.Builder.create(this, "PersonalizationAgentRuntimeId")
        .value(runtime.getAttrAgentRuntimeId())
        .description("Runtime ID of the Personalization Agent")
        .build();

    CfnOutput.Builder.create(this, "PersonalizationSystemPromptArn")
        .value(systemPrompt.getPromptArn())
        .description("ARN of the personalization agent's system prompt in Bedrock Prompt Management")
        .build();

    CfnOutput.Builder.create(this, "PersonalizationSystemPromptVersion")
        .value(systemPrompt.getPromptVersion())
        .description("Pinned version of the personalization agent's system prompt")
        .build();

    CfnOutput.Builder.create(this, "PersonalizationAgentImageUri")
        .value(personalizationAgentImage.getImageUri())
        .description("Container image URI for Personalization Agent")
        .build();

    CfnOutput.Builder.create(this, "GatewayId")
        .value(gatewayResource.getAttString("GatewayId"))
        .description("ID of the Personalization Agent Gateway")
        .build();

    CfnOutput.Builder.create(this, "BrowsingKbLambdaArn")
        .value(browsingKbLambda.getFunctionArn())
        .description("ARN of the Browsing Knowledge Base Lambda")
        .build();

    CfnOutput.Builder.create(this, "CustomerDatabaseLambdaArn")
        .value(customerDbLambda.getFunctionArn())
        .description("ARN of the Customer Database Lambda")
        .build();

    // Granular CDK-nag suppressions targeting specific policies to avoid catching unintended violations
    // Gateway provider managed policy (IAM4)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/PersonalizationAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK custom resource provider requires AWSLambdaBasicExecutionRole for CloudFormation"
                + " integration")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider inline policy (IAM5)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/PersonalizationAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("CDK custom resource provider requires broad AgentCore permissions to create gateway"
                + " resources during deployment")
            .appliesTo(List.of("Action::bedrock-agentcore:*", "Resource::*"))
            .build()));

    // Suppress Lambda service role managed policies (standard CDK pattern)
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/PersonalizationAgentStack/CustomerDatabaseLambda/ServiceRole",
        "/PersonalizationAgentStack/BrowsingKbLambda/ServiceRole"),
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("Lambda functions require AWSLambdaBasicExecutionRole for CloudWatch logging")
            .build()));

    // Lambda runtime suppressions
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/PersonalizationAgentStack/CustomerDatabaseLambda/Resource",
        "/PersonalizationAgentStack/BrowsingKbLambda/Resource",
        "/PersonalizationAgentStack/GatewayProvider/Resource"),
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("Lambda runtime version is explicitly set to the Java 25 managed runtime")
            .build()));
  }
}
