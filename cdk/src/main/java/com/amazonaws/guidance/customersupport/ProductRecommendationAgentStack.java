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

public class ProductRecommendationAgentStack extends Stack {

  private static final String SPONSORED_PRODUCTS_LAMBDA_DIR =
      "../gateways/product-recommendation-gateway/lambdas/sponsored-products-lambda";

  private static final String SPONSORED_PRODUCTS_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts"
          + ".SponsoredProductsHandler::handleRequest";

  private static final String ORGANIC_PRODUCTS_LAMBDA_DIR =
      "../gateways/product-recommendation-gateway/lambdas/organic-products-lambda";

  private static final String ORGANIC_PRODUCTS_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.productrecommendation.organicproducts"
          + ".OrganicProductsHandler::handleRequest";

  public ProductRecommendationAgentStack(final Construct scope, final String id,
      final AgentStackProps props) {
    super(scope, id, props);

    // Create Sponsored Products Lambda (Java)
    Function sponsoredProductsLambda = ToolLambda.create(this, "SponsoredProductsLambda",
        SPONSORED_PRODUCTS_LAMBDA_DIR, SPONSORED_PRODUCTS_LAMBDA_HANDLER,
        "sponsored-products-lambda.jar");

    // Create Organic Products Lambda (Java)
    Function organicProductsLambda = ToolLambda.create(this, "OrganicProductsLambda",
        ORGANIC_PRODUCTS_LAMBDA_DIR, ORGANIC_PRODUCTS_LAMBDA_HANDLER,
        "organic-products-lambda.jar");

    // Add permission for Gateway to invoke Sponsored Products Lambda
    sponsoredProductsLambda.addPermission("GatewayInvokePermission", Permission.builder()
        .principal(new ArnPrincipal(props.getExecutionRoleArn()))
        .action("lambda:InvokeFunction")
        .build());

    // Add permission for Gateway to invoke Organic Products Lambda
    organicProductsLambda.addPermission("GatewayInvokePermission", Permission.builder()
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

    // Gateway custom resource provider (shared Java module), serving both gateways below
    Function gatewayProvider = GatewayProvider.function(this, "GatewayProvider", gatewayProviderRole);

    // Load tool schemas
    String sponsoredToolSchema = Json.readFile(
        "../gateways/product-recommendation-gateway/lambdas/sponsored-products-lambda/src/main/resources/schemas/sponsored-products-tools.json");

    String organicToolSchema = Json.readFile(
        "../gateways/product-recommendation-gateway/lambdas/organic-products-lambda/src/main/resources/schemas/organic-products-tools.json");

    // Create Sponsored Products Gateway (Gateway 1 -> Target 1 -> Lambda 1)
    CustomResource sponsoredGatewayResource =
        CustomResource.Builder.create(this, "SponsoredProductsGateway")
            .serviceToken(gatewayProvider.getFunctionArn())
            .properties(Json.map(
                "Version", "1.0",
                "GatewayName", "sponsored-products-gw",
                "GatewayDescription", "Gateway for Sponsored Products tools",
                // The gateway and its policy engine are made by SDK calls, so the app's tag
                // aspect never reaches them and the provider tags them from here. See StackTag.
                "Tags", StackTag.property(this),
                "GatewayRoleArn", props.getExecutionRoleArn(),
                "CognitoDiscoveryUrl", props.getCognitoDiscoveryUrl(),
                "CognitoClientId", props.getCognitoClientId(),
                "Targets", Json.stringify(List.of(Json.map(
                    "name", "sponsored-products",
                    "lambdaArn", sponsoredProductsLambda.getFunctionArn(),
                    "toolSchema", sponsoredToolSchema)))))
            .build();

    // Ensure Sponsored Gateway creation waits for Lambda
    sponsoredGatewayResource.getNode().addDependency(sponsoredProductsLambda);

    // Create Organic Products Gateway (Gateway 2 -> Target 1 -> Lambda 2)
    CustomResource organicGatewayResource =
        CustomResource.Builder.create(this, "OrganicProductsGateway")
            .serviceToken(gatewayProvider.getFunctionArn())
            .properties(Json.map(
                "Version", "1.0",
                "GatewayName", "organic-products-gw",
                "GatewayDescription", "Gateway for Organic Products tools",
                "Tags", StackTag.property(this),
                "GatewayRoleArn", props.getExecutionRoleArn(),
                "CognitoDiscoveryUrl", props.getCognitoDiscoveryUrl(),
                "CognitoClientId", props.getCognitoClientId(),
                "Targets", Json.stringify(List.of(Json.map(
                    "name", "organic-products",
                    "lambdaArn", organicProductsLambda.getFunctionArn(),
                    "toolSchema", organicToolSchema)))))
            .build();

    // Ensure Organic Gateway creation waits for Lambda
    organicGatewayResource.getNode().addDependency(organicProductsLambda);

    // Gateway application logs and service spans are discarded unless a delivery is
    // configured for them. Without this the trace jumps straight from the agent to the tool
    // result with nothing explaining the gateway hop in between.
    ObservabilityDelivery.forGateway(this, "SponsoredGatewayObservability",
        sponsoredGatewayResource.getAttString("GatewayId"),
        "product-recommendation-sponsored-gateway");
    ObservabilityDelivery.forGateway(this, "OrganicGatewayObservability",
        organicGatewayResource.getAttString("GatewayId"),
        "product-recommendation-organic-gateway");

    // Build and push agent container image
    DockerImageAsset productRecommendationAgentImage =
        AgentImage.builder(this, "ProductRecommendationAgentImage",
                "../agents/product-recommendation-agent")
            .build();

    // The agent's system prompt, deployed to Bedrock Prompt Management rather than baked into
    // the agent image.
    ProductRecommendationSystemPrompt systemPrompt =
        new ProductRecommendationSystemPrompt(this, "ProductRecommendationSystemPrompt");
    Policy promptAccess = systemPrompt.grantRead(props.getExecutionRoleArn());

    // Create AgentCore Runtime
    CfnRuntime runtime = CfnRuntime.Builder.create(this, "ProductRecommendationAgentRuntime")
        .agentRuntimeName("cust_support_" + Names.uniqueId(this).substring(0, 20))
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri(productRecommendationAgentImage.getImageUri())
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
        .description("Product Recommendation Agent Runtime")
        // Read by the Spring Boot agent's application.yaml. No memory id: this agent is
        // stateless, answering each product search from the gateways' catalogues.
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
            Map.entry("SPONSORED_GATEWAY_ID", sponsoredGatewayResource.getAttString("GatewayId")),
            Map.entry("ORGANIC_GATEWAY_ID", organicGatewayResource.getAttString("GatewayId")),
            Map.entry("AWS_REGION", getRegion()),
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
        .description("Runtime ID for Product Recommendation Agent")
        .tier(ParameterTier.STANDARD)
        .build();

    // Outputs
    CfnOutput.Builder.create(this, "ProductRecommendationAgentRuntimeArn")
        .value(runtime.getAttrAgentRuntimeArn())
        .description("ARN of the Product Recommendation Agent Runtime")
        .exportName("ProductRecommendationAgentStack-RuntimeArn")
        .build();

    CfnOutput.Builder.create(this, "ProductRecommendationAgentRuntimeId")
        .value(runtime.getAttrAgentRuntimeId())
        .description("Runtime ID of the Product Recommendation Agent")
        .build();

    CfnOutput.Builder.create(this, "ProductRecommendationSystemPromptArn")
        .value(systemPrompt.getPromptArn())
        .description("ARN of the product recommendation agent's system prompt in Bedrock Prompt Management")
        .build();

    CfnOutput.Builder.create(this, "ProductRecommendationSystemPromptVersion")
        .value(systemPrompt.getPromptVersion())
        .description("Pinned version of the product recommendation agent's system prompt")
        .build();

    CfnOutput.Builder.create(this, "ProductRecommendationAgentImageUri")
        .value(productRecommendationAgentImage.getImageUri())
        .description("Container image URI for Product Recommendation Agent")
        .build();

    CfnOutput.Builder.create(this, "SponsoredGatewayId")
        .value(sponsoredGatewayResource.getAttString("GatewayId"))
        .description("ID of the Sponsored Products Gateway")
        .build();

    CfnOutput.Builder.create(this, "OrganicGatewayId")
        .value(organicGatewayResource.getAttString("GatewayId"))
        .description("ID of the Organic Products Gateway")
        .build();

    CfnOutput.Builder.create(this, "SponsoredProductsLambdaArn")
        .value(sponsoredProductsLambda.getFunctionArn())
        .description("ARN of the Sponsored Products Lambda")
        .build();

    CfnOutput.Builder.create(this, "OrganicProductsLambdaArn")
        .value(organicProductsLambda.getFunctionArn())
        .description("ARN of the Organic Products Lambda")
        .build();

    // Granular CDK-nag suppressions following established pattern
    // Lambda service role managed policies (Category 2: Standard AWS Patterns)
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/ProductRecommendationAgentStack/SponsoredProductsLambda/ServiceRole/Resource",
        "/ProductRecommendationAgentStack/OrganicProductsLambda/ServiceRole/Resource"),
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("Lambda functions require AWSLambdaBasicExecutionRole for CloudWatch logging")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider managed policy (Category 1: CDK Deployment Infrastructure)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/ProductRecommendationAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK custom resource provider requires AWSLambdaBasicExecutionRole for CloudFormation"
                + " integration")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider wildcard permissions (Category 1: CDK Deployment Infrastructure)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/ProductRecommendationAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("CDK custom resource provider requires broad AgentCore permissions to create gateway"
                + " resources during deployment")
            .appliesTo(List.of("Action::bedrock-agentcore:*", "Resource::*"))
            .build()));

    // Lambda runtime suppressions
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/ProductRecommendationAgentStack/SponsoredProductsLambda/Resource",
        "/ProductRecommendationAgentStack/OrganicProductsLambda/Resource",
        "/ProductRecommendationAgentStack/GatewayProvider/Resource"),
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("Lambda runtime version is explicitly set to the Java 25 managed runtime")
            .build()));
  }
}
