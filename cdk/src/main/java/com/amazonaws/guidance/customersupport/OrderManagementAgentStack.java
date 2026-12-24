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

public class OrderManagementAgentStack extends Stack {

  private static final String ORDERS_LAMBDA_DIR =
      "../gateways/order-management-gateway/lambdas/orders-lambda";

  private static final String ORDERS_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.ordermanagement.orders.OrdersHandler"
          + "::handleRequest";

  private static final String INVENTORY_LAMBDA_DIR =
      "../gateways/order-management-gateway/lambdas/inventory-lambda";

  private static final String INVENTORY_LAMBDA_HANDLER =
      "com.amazonaws.guidance.customersupport.ordermanagement.inventory.InventoryHandler"
          + "::handleRequest";

  /** The product no tool on this gateway will answer for, as a customer would name it. */
  private static final String BLOCKED_PRODUCT = "apple watch";

  /**
   * Bars every tool on this gateway from being called about {@link #BLOCKED_PRODUCT}, now and as
   * tools are added.
   *
   * <p>The engine evaluates each call against the arguments the agent passed, which arrive as
   * {@code context.input} keyed by the property names in the target's tool schema. Matching
   * there rather than on the caller is what makes this a rule about the product instead of a
   * rule about one customer.
   *
   * <p>Cedar allows no wildcard over actions, but leaving {@code action} unconstrained matches
   * all of them, which is what makes this hold for tools that do not exist yet. The {@code has}
   * guards are what keep it off the tools that take no product name: {@code get_orders} and both
   * summary tools carry no {@code product_name}, so the condition is false for them rather than
   * an evaluation error.
   *
   * <p>{@code resource} is constrained to the gateway type because the API rejects a wholly
   * unconstrained resource. Constraining it to this gateway's ARN is not possible from here -
   * the ARN is only known once the gateway exists - and is unnecessary while the engine is
   * attached to this gateway alone.
   *
   * <p><strong>The casings are enumerated because Cedar cannot fold them.</strong> {@code like}
   * takes only {@code *} as a wildcard - no character classes - and the language has no
   * lowercasing function, so each spelling a model might emit has to be listed. The four below
   * cover what one realistically sends; something like {@code APple watch} would get through,
   * and nothing downstream re-checks. The inventory tool itself lowercases before matching, so
   * this is the only place casing is reasoned about.
   */
  private static final String BLOCK_PRODUCT_POLICY = """
      forbid(
        principal is AgentCore::OAuthUser,
        action,
        resource is AgentCore::Gateway
      )
      when {
        context has "input" &&
        context.input has "product_name" &&
        (context.input.product_name like "*apple watch*" ||
         context.input.product_name like "*Apple Watch*" ||
         context.input.product_name like "*Apple watch*" ||
         context.input.product_name like "*APPLE WATCH*")
      };""";

  /**
   * Lets customers keep using the gateway for everything else (DO NOT REMOVE).
   *
   * <p>Cedar is default-deny, and an attached policy engine authorizes every tool call. Without
   * this baseline the forbid above would not merely block one product - the gateway would refuse
   * every call, because nothing would permit them.
   */
  private static final String ALLOW_CUSTOMERS_POLICY = """
      permit(
        principal is AgentCore::OAuthUser,
        action,
        resource is AgentCore::Gateway
      );""";

  /**
   * Both statements above are gateway-wide by design, and the Cedar analyzer rejects them on
   * exactly that breadth under its default {@code FAIL_ON_ANY_FINDINGS} - the permit as "Overly
   * Permissive", the forbid as "Overly Restrictive". The findings are accurate and intended, so
   * they are accepted rather than worked around.
   */
  private static final String IGNORE_ANALYZER_FINDINGS = "IGNORE_ALL_FINDINGS";

  public OrderManagementAgentStack(final Construct scope, final String id, final AgentStackProps props) {
    super(scope, id, props);

    // Build and push container image
    DockerImageAsset orderManagementAgentImage =
        AgentImage.builder(this, "OrderManagementAgentImage", "../agents/order-management-agent")
            .build();

    // Orders Lambda (Java)
    Function ordersLambda = ToolLambda.create(this, "OrdersLambda", ORDERS_LAMBDA_DIR,
        ORDERS_LAMBDA_HANDLER, "orders-lambda.jar");

    // Inventory Lambda (Java)
    Function inventoryLambda = ToolLambda.create(this, "InventoryLambda", INVENTORY_LAMBDA_DIR,
        INVENTORY_LAMBDA_HANDLER, "inventory-lambda.jar");

    // Add permission for Gateway to invoke Orders Lambda
    ordersLambda.addPermission("GatewayInvokePermission", Permission.builder()
        .principal(new ArnPrincipal(props.getExecutionRoleArn()))
        .action("lambda:InvokeFunction")
        .build());

    // Add permission for Gateway to invoke Inventory Lambda
    inventoryLambda.addPermission("GatewayInvokePermission", Permission.builder()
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
    String ordersToolSchema =
        Json.readFile("../gateways/order-management-gateway/lambdas/orders-lambda/src/main/resources/schemas/orders-tools.json");

    String inventoryToolSchema =
        Json.readFile("../gateways/order-management-gateway/lambdas/inventory-lambda/src/main/resources/schemas/inventory-tools.json");

    // Gateway Custom Resource with targets
    CustomResource gatewayResource = CustomResource.Builder.create(this, "OrderManagementGateway")
        .serviceToken(gatewayProvider.getFunctionArn())
        .properties(Json.map(
            "Version", "1.1",
            "GatewayName", "order-management-gateway-" + Names.uniqueId(this),
            "GatewayDescription", "Gateway for Order Management Agent tools",
            // The gateway and its policy engine are made by SDK calls, so the app's tag aspect
            // never reaches them and the provider tags them from here. See StackTag.
            "Tags", StackTag.property(this),
            "GatewayRoleArn", props.getExecutionRoleArn(),
            "CognitoDiscoveryUrl", props.getCognitoDiscoveryUrl(),
            "CognitoClientId", props.getCognitoClientId(),
            // AgentCore Policy. The engine authorizes every tool call the gateway serves, so
            // the pair of statements has to be read together: the permit is what keeps the
            // customers working, the forbid is what stops one product being asked about.
            "PolicyEngineName", "OrderManagementGateway_" + Names.uniqueId(this).substring(0, 20),
            "PolicyEngineDescription",
            "Authorizes tool calls through the Order Management Agent Gateway",
            "PolicyEngineMode", "ENFORCE",
            "Policies", Json.stringify(List.of(
                Json.map(
                    "name", "AllowCustomers_" + Names.uniqueId(this).substring(0, 20),
                    "description", "Baseline permit; Cedar denies everything without it",
                    "statement", ALLOW_CUSTOMERS_POLICY,
                    "validationMode", IGNORE_ANALYZER_FINDINGS),
                Json.map(
                    "name", "BlockProduct_" + Names.uniqueId(this).substring(0, 20),
                    "description", "Bars every tool from being called about '" + BLOCKED_PRODUCT + "'",
                    "statement", BLOCK_PRODUCT_POLICY,
                    "validationMode", IGNORE_ANALYZER_FINDINGS))),
            "Targets", Json.stringify(List.of(
                Json.map(
                    "name", "orders",
                    "lambdaArn", ordersLambda.getFunctionArn(),
                    "toolSchema", ordersToolSchema),
                Json.map(
                    "name", "inventory",
                    "lambdaArn", inventoryLambda.getFunctionArn(),
                    "toolSchema", inventoryToolSchema)))))
        .build();

    // Ensure Gateway creation waits for Lambdas
    gatewayResource.getNode().addDependency(ordersLambda);
    gatewayResource.getNode().addDependency(inventoryLambda);

    // Gateway application logs and service spans are discarded unless a delivery is
    // configured for them. Without this the trace jumps straight from the agent to the tool
    // result with nothing explaining the gateway hop in between.
    ObservabilityDelivery.forGateway(this, "GatewayObservability",
        gatewayResource.getAttString("GatewayId"), "order-management-gateway");

    // The agent's system prompt, deployed to Bedrock Prompt Management rather than baked into
    // the agent image.
    OrderManagementSystemPrompt systemPrompt =
        new OrderManagementSystemPrompt(this, "OrderManagementSystemPrompt");
    Policy promptAccess = systemPrompt.grantRead(props.getExecutionRoleArn());

    // AgentCore Runtime
    CfnRuntime runtime = CfnRuntime.Builder.create(this, "OrderManagementAgentRuntime")
        .agentRuntimeName("cust_support_" + Names.uniqueId(this).substring(0, 20))
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri(orderManagementAgentImage.getImageUri())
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
        .description("Customer Support Order Management Agent Runtime")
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
        .description("Runtime ID for Order Management Agent")
        .tier(ParameterTier.STANDARD)
        .build();

    // Outputs
    CfnOutput.Builder.create(this, "OrderManagementAgentRuntimeArn")
        .value(runtime.getAttrAgentRuntimeArn())
        .description("ARN of the Order Management Agent Runtime")
        .build();

    CfnOutput.Builder.create(this, "OrderManagementAgentRuntimeId")
        .value(runtime.getAttrAgentRuntimeId())
        .description("Runtime ID of the Order Management Agent")
        .build();

    CfnOutput.Builder.create(this, "OrderManagementSystemPromptArn")
        .value(systemPrompt.getPromptArn())
        .description("ARN of the order management agent's system prompt in Bedrock Prompt Management")
        .build();

    CfnOutput.Builder.create(this, "OrderManagementSystemPromptVersion")
        .value(systemPrompt.getPromptVersion())
        .description("Pinned version of the order management agent's system prompt")
        .build();

    CfnOutput.Builder.create(this, "OrderManagementAgentImageUri")
        .value(orderManagementAgentImage.getImageUri())
        .description("Container image URI for Order Management Agent")
        .build();

    CfnOutput.Builder.create(this, "GatewayId")
        .value(gatewayResource.getAttString("GatewayId"))
        .description("ID of the Order Management Agent Gateway")
        .build();

    CfnOutput.Builder.create(this, "OrdersLambdaArn")
        .value(ordersLambda.getFunctionArn())
        .description("ARN of the Orders Lambda")
        .build();

    CfnOutput.Builder.create(this, "InventoryLambdaArn")
        .value(inventoryLambda.getFunctionArn())
        .description("ARN of the Inventory Lambda")
        .build();

    // Granular CDK-nag suppressions following PersonalizationAgentStack pattern
    // Lambda service role managed policies (Category 2: Standard AWS Patterns)
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/OrderManagementAgentStack/OrdersLambda/ServiceRole/Resource",
        "/OrderManagementAgentStack/InventoryLambda/ServiceRole/Resource"),
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("Lambda functions require AWSLambdaBasicExecutionRole for CloudWatch logging")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider managed policy (Category 1: CDK Deployment Infrastructure)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/OrderManagementAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK custom resource provider requires AWSLambdaBasicExecutionRole for CloudFormation"
                + " integration")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Gateway provider wildcard permissions (Category 1: CDK Deployment Infrastructure)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/OrderManagementAgentStack/GatewayProviderRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("CDK custom resource provider requires broad AgentCore permissions to create gateway"
                + " resources during deployment")
            .appliesTo(List.of("Action::bedrock-agentcore:*", "Resource::*"))
            .build()));

    // Lambda runtime suppressions
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/OrderManagementAgentStack/OrdersLambda/Resource",
        "/OrderManagementAgentStack/InventoryLambda/Resource",
        "/OrderManagementAgentStack/GatewayProvider/Resource"),
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("Lambda runtime version is explicitly set to the Java 25 managed runtime")
            .build()));
  }
}
