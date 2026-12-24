package com.amazonaws.guidance.customersupport;

import io.github.cdklabs.cdknag.NagPackSuppression;
import io.github.cdklabs.cdknag.NagSuppressions;
import software.amazon.awscdk.Aws;
import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.Duration;
import software.amazon.awscdk.IgnoreMode;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.services.bedrockagentcore.CfnMemory;
import software.amazon.awscdk.services.bedrockagentcore.CfnRuntime;
import software.amazon.awscdk.services.cloudwatch.Alarm;
import software.amazon.awscdk.services.cloudwatch.ComparisonOperator;
import software.amazon.awscdk.services.cloudwatch.Metric;
import software.amazon.awscdk.services.cloudwatch.TreatMissingData;
import software.amazon.awscdk.services.cognito.AccountRecovery;
import software.amazon.awscdk.services.cognito.AuthFlow;
import software.amazon.awscdk.services.cognito.ClientAttributes;
import software.amazon.awscdk.services.cognito.CognitoDomainOptions;
import software.amazon.awscdk.services.cognito.Mfa;
import software.amazon.awscdk.services.cognito.OAuthFlows;
import software.amazon.awscdk.services.cognito.OAuthScope;
import software.amazon.awscdk.services.cognito.OAuthSettings;
import software.amazon.awscdk.services.cognito.PasswordPolicy;
import software.amazon.awscdk.services.cognito.SignInAliases;
import software.amazon.awscdk.services.cognito.StandardAttributesMask;
import software.amazon.awscdk.services.cognito.StringAttribute;
import software.amazon.awscdk.services.cognito.UserPool;
import software.amazon.awscdk.services.cognito.UserPoolClient;
import software.amazon.awscdk.services.cognito.UserPoolDomain;
import software.amazon.awscdk.services.cognito.UserVerificationConfig;
import software.amazon.awscdk.services.cognito.VerificationEmailStyle;
import software.amazon.awscdk.services.ecr.assets.DockerImageAsset;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.PolicyDocument;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.amazon.awscdk.services.iam.Role;
import software.amazon.awscdk.services.iam.ServicePrincipal;
import software.amazon.awscdk.services.ssm.ParameterTier;
import software.amazon.awscdk.services.ssm.StringParameter;
import software.constructs.Construct;

import java.util.List;
import java.util.Map;

public class CustomerSupportAssistantStack extends Stack {

  public String getOrderManagementRuntimeIdParameterName() {
    return "/" + getStackName() + "/order-management-agent/runtime-id";
  }

  public String getPersonalizationRuntimeIdParameterName() {
    return "/" + getStackName() + "/personalization-agent/runtime-id";
  }

  public String getProductRecommendationRuntimeIdParameterName() {
    return "/" + getStackName() + "/product-recommendation-agent/runtime-id";
  }

  public String getTroubleshootingRuntimeIdParameterName() {
    return "/" + getStackName() + "/troubleshooting-agent/runtime-id";
  }

  /**
   * Where BrowserAgentStack publishes its runtime id.
   *
   * <p>
   * Read by the supervisor the same way every other sub-agent's is, through
   * {@code BROWSER_AGENT_RUNTIME_ID_PARAM}, which its {@code captureWebPage} tool resolves to
   * find the runtime to invoke.
   */
  public String getBrowserRuntimeIdParameterName() {
    return "/" + getStackName() + "/browser-agent/runtime-id";
  }

  /** Where this stack publishes the guardrail's id for the agent stacks to read at deploy time. */
  public String getGuardrailIdParameterName() {
    return "/" + getStackName() + "/guardrail/id";
  }

  /** Where this stack publishes the guardrail's pinned version, alongside its id. */
  public String getGuardrailVersionParameterName() {
    return "/" + getStackName() + "/guardrail/version";
  }

  public CustomerSupportAssistantStack(final Construct scope, final String id, final StackProps props) {
    super(scope, id, props);

    // Cognito User Pool for Authentication
    UserPool userPool = UserPool.Builder.create(this, "CustomerSupportUserPool")
        .userPoolName("customer-support-users")
        .signInAliases(SignInAliases.builder()
            .email(true)
            .username(false)
            .build())
        .passwordPolicy(PasswordPolicy.builder()
            .minLength(12)
            .requireLowercase(true)
            .requireUppercase(true)
            .requireDigits(true)
            .requireSymbols(true)
            .build())
        .mfa(Mfa.OPTIONAL)
        .accountRecovery(AccountRecovery.EMAIL_ONLY)
        .selfSignUpEnabled(true)
        .userVerification(UserVerificationConfig.builder()
            .emailSubject("Customer Support - Verify your account")
            .emailBody("Please verify your account by clicking {##Verify Email##}")
            .emailStyle(VerificationEmailStyle.LINK)
            .build())
        .customAttributes(Map.of("customer_id", StringAttribute.Builder.create()
            .minLen(1)
            .maxLen(256)
            .mutable(true)
            .build()))
        .removalPolicy(RemovalPolicy.DESTROY) // For development/testing
        .build();

    // Cognito User Pool Client for JWT token issuance
    UserPoolClient userPoolClient = UserPoolClient.Builder.create(this, "CustomerSupportClient")
        .userPool(userPool)
        .userPoolClientName("customer-support-client")
        .generateSecret(false) // Public client for web applications
        .authFlows(AuthFlow.builder()
            .userSrp(true)
            .userPassword(true) // Enable for OAuth testing as per AWS docs
            .adminUserPassword(true) // Enable for testing purposes
            .build())
        .oAuth(OAuthSettings.builder()
            .flows(OAuthFlows.builder()
                .authorizationCodeGrant(true)
                .implicitCodeGrant(false) // More secure flow
                .build())
            .scopes(List.of(
                OAuthScope.OPENID,
                OAuthScope.EMAIL,
                OAuthScope.PROFILE))
            .callbackUrls(List.of("https://localhost:3000/callback")) // Will be updated for production
            .logoutUrls(List.of("https://localhost:3000/logout"))
            .build())
        .readAttributes(new ClientAttributes()
            .withStandardAttributes(StandardAttributesMask.builder()
                .email(true)
                .emailVerified(true)
                .build())
            .withCustomAttributes("customer_id"))
        .idTokenValidity(Duration.hours(1))
        .accessTokenValidity(Duration.hours(1))
        .refreshTokenValidity(Duration.days(30))
        .preventUserExistenceErrors(true) // Security best practice
        .build();

    // Cognito User Pool Domain for hosted UI
    UserPoolDomain userPoolDomain = UserPoolDomain.Builder.create(this, "CustomerSupportDomain")
        .userPool(userPool)
        .cognitoDomain(CognitoDomainOptions.builder()
            // Use simple CloudFormation tokens (no complex functions)
            .domainPrefix("customer-support-" + Aws.ACCOUNT_ID + "-" + Aws.REGION)
            .build())
        .build();

    // AgentCore Memory holding customer support conversation history.
    //
    // Three strategies give the supervisor agent its recall: facts extracted per actor,
    // learned preferences per actor, and a summary per session. The namespace placeholders
    // are filled in by AgentCore from the actor and session on each event.
    CfnMemory memory = CfnMemory.Builder.create(this, "CustomerSupportMemory")
        .name("customer_support_memory")
        .description(
            "Customer support conversation memory with semantic, summary, and user preference strategies")
        .eventExpiryDuration(7)
        .memoryStrategies(List.of(
            CfnMemory.MemoryStrategyProperty.builder()
                .semanticMemoryStrategy(CfnMemory.SemanticMemoryStrategyProperty.builder()
                    .name("FactExtractor")
                    .namespaces(List.of("/facts/{actorId}"))
                    .build())
                .build(),
            CfnMemory.MemoryStrategyProperty.builder()
                .userPreferenceMemoryStrategy(CfnMemory.UserPreferenceMemoryStrategyProperty.builder()
                    .name("PreferenceLearner")
                    .namespaces(List.of("/preferences/{actorId}"))
                    .build())
                .build(),
            CfnMemory.MemoryStrategyProperty.builder()
                .summaryMemoryStrategy(CfnMemory.SummaryMemoryStrategyProperty.builder()
                    .name("SessionSummarizer")
                    .namespaces(List.of("/summaries/{actorId}/{sessionId}"))
                    .build())
                .build()))
        .build();

    // Output memory resource info
    CfnOutput.Builder.create(this, "MemoryArn")
        .value(memory.getAttrMemoryArn())
        .description("ARN of the AgentCore Memory")
        .build();

    CfnOutput.Builder.create(this, "MemoryId")
        .value(memory.getAttrMemoryId())
        .description("AgentCore Memory ID")
        .exportName("CustomerSupportAssistantStack-MemoryId")
        .build();

    // Account-wide prerequisite for everything observability related: without it the agents'
    // spans are exported and stored but never indexed, so the GenAI Observability console
    // stays empty. Deliberately never turned off again - see the construct.
    TransactionSearch transactionSearch = new TransactionSearch(this, "TransactionSearch");

    // Memory emits application logs and service spans but has no delivery configured out of
    // the box, so both are dropped. Without this, a trace shows the model call with an
    // unexplained gap where the conversation history was retrieved.
    ObservabilityDelivery memoryObservability = new ObservabilityDelivery(
        this, "MemoryObservability", memory.getAttrMemoryArn(), "customer-support-memory");
    memoryObservability.getNode().addDependency(transactionSearch);

    // Guardrail evaluated on every call the agents make to their model. Created before the
    // execution role below so that ApplyGuardrail can be scoped to this guardrail's ARN.
    CustomerSupportGuardrail guardrail = new CustomerSupportGuardrail(this, "CustomerSupportGuardrail");

    // The supervisor's system prompt, deployed to Bedrock Prompt Management rather than baked
    // into the agent image. Created before the execution role below so that GetPrompt can be
    // scoped to this prompt's ARN.
    SupervisorSystemPrompt systemPrompt = new SupervisorSystemPrompt(this, "SupervisorSystemPrompt");

    // IAM Role for AgentCore execution with Bedrock and Memory access - MOVED AFTER MEMORY CREATION
    Role agentExecutionRole = Role.Builder.create(this, "CustomerSupportAgentExecutionRole")
        .assumedBy(new ServicePrincipal("bedrock-agentcore.amazonaws.com"))
        .description("Execution role for Customer Support AgentCore agents")
        .inlinePolicies(Json.ordered(
            Map.entry("BedrockAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "bedrock:InvokeModel",
                            "bedrock:InvokeModelWithResponseStream",
                            "bedrock:GetFoundationModel",
                            "bedrock:ListFoundationModels"))
                        .resources(List.of(
                            "arn:aws:bedrock:" + getRegion() + "::foundation-model/*",
                            "arn:aws:bedrock:*:" + getAccount() + ":inference-profile/*",
                            "arn:aws:bedrock:*::foundation-model/*"))
                        .build()))
                .build()),
            Map.entry("GuardrailAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        // Required both for a standalone ApplyGuardrail call and for passing
                        // the guardrail on Converse/InvokeModel
                        .actions(List.of("bedrock:ApplyGuardrail"))
                        .resources(List.of(guardrail.getGuardrailArn()))
                        .build()))
                .build()),
            Map.entry("PromptManagementAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of("bedrock:GetPrompt"))
                        // Both forms: the prompt's own ARN is what a DRAFT read authorises
                        // against, while reading a pinned version authorises against the
                        // version-qualified ARN, arn:...:prompt/ID:1.
                        .resources(List.of(
                            systemPrompt.getPromptArn(),
                            systemPrompt.getPromptArn() + ":*"))
                        .build()))
                .build()),
            Map.entry("AgentCoreMemoryAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "bedrock:CreateMemorySession",
                            "bedrock:DeleteMemorySession",
                            "bedrock:GetMemorySession",
                            "bedrock:ListMemorySessions",
                            "bedrock:PutMemoryEvents",
                            "bedrock:GetMemoryEvents",
                            "bedrock:QueryMemory",
                            // AgentCore Memory Data Plane permissions
                            "bedrock-agentcore:CreateEvent",
                            "bedrock-agentcore:DeleteEvent",
                            "bedrock-agentcore:GetEvent",
                            "bedrock-agentcore:ListEvents",
                            "bedrock-agentcore:DeleteMemoryRecord",
                            "bedrock-agentcore:GetMemoryRecord",
                            "bedrock-agentcore:ListMemoryRecords",
                            "bedrock-agentcore:RetrieveMemoryRecords",
                            // Control plane, and the one action here that is read at
                            // startup rather than per turn: the supervisor asks the memory
                            // which strategies it has to build a retrieval advisor per
                            // strategy. Without it the agent fails to start rather than
                            // quietly losing recall.
                            "bedrock-agentcore:GetMemory",
                            "bedrock-agentcore:ListActors",
                            "bedrock-agentcore:ListSessions"))
                        .resources(List.of(
                            "arn:aws:bedrock:" + getRegion() + ":" + getAccount() + ":memory/"
                                + memory.getAttrMemoryId(),
                            memory.getAttrMemoryArn()))
                        .build()))
                .build()),
            Map.entry("AgentCoreWorkloadIdentityAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "bedrock-agentcore:GetWorkloadAccessToken",
                            "bedrock-agentcore:GetWorkloadAccessTokenForJWT",
                            "bedrock-agentcore:GetWorkloadAccessTokenForUserId"))
                        .resources(List.of(
                            "arn:aws:bedrock-agentcore:" + getRegion() + ":" + getAccount()
                                + ":workload-identity-directory/default",
                            "arn:aws:bedrock-agentcore:" + getRegion() + ":" + getAccount()
                                + ":workload-identity-directory/default/workload-identity/*"))
                        .build(),
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of("bedrock-agentcore:InvokeAgentRuntime"))
                        // Allow invocation of customer support agent runtimes only
                        .resources(List.of("arn:aws:bedrock-agentcore:" + getRegion() + ":" + getAccount()
                            + ":agent-runtime/cust_support_*"))
                        .build()))
                .build()),
            // This role is also the gateway role, and the Order Management gateway attaches an
            // AgentCore Policy engine to authorize its tool calls. All three actions are needed
            // and only the first shows up at deployment time: CreateGateway validates the role
            // can GetPolicyEngine, while the other two are what the gateway calls per request.
            // Granting the read alone deploys cleanly and then denies every tool call.
            Map.entry("AgentCorePolicyEngineAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "bedrock-agentcore:GetPolicyEngine",
                            "bedrock-agentcore:AuthorizeAction",
                            "bedrock-agentcore:PartiallyAuthorizeActions"))
                        // Both resource types, because an authorization decision names the
                        // gateway it is being made for as well as the engine making it. The
                        // pre-flight CreateGateway runs (session name GenesisPolicyEngineCheck)
                        // calls AuthorizeAction against the *gateway* ARN, so a policy naming
                        // only the engine fails the create with an AccessDeniedException that
                        // reads as if the engine were at fault.
                        // Neither id can be named exactly: the engine's carries a
                        // service-generated suffix that does not exist until the custom resource
                        // creates it, and the gateway's is its requested name lowercased with a
                        // suffix appended, so only its prefix is known here.
                        .resources(List.of(
                            "arn:aws:bedrock-agentcore:" + getRegion() + ":"
                                + getAccount() + ":policy-engine/*",
                            "arn:aws:bedrock-agentcore:" + getRegion() + ":"
                                + getAccount() + ":gateway/order-management-gateway-*"))
                        .build()))
                .build()),
            // The browser agent opens an AgentCore Browser session as this role and drives it
            // over the CDP WebSocket the session hands back. StartBrowserSession is what
            // creates it, ConnectBrowserAutomationStream is what the signed WebSocket
            // authorises against, and StopBrowserSession is what ends the billing - a session
            // left open runs until its timeout expires. The read actions are what the library
            // uses to wait for a session to become ready before connecting.
            //
            // Two resources, because the built-in browser is not ours. AGENTCORE_BROWSER_IDENTIFIER
            // points the runtime at aws.browser.v1, an AWS-managed browser that lives in the
            // service's own account rather than in this one, so its ARN carries the literal
            // account id "aws":
            //
            //   arn:aws:bedrock-agentcore:<region>:aws:browser/aws.browser.v1
            //
            // An account-scoped wildcard cannot match that - a wildcard never spans accounts -
            // and the deny it produces reads as if the action were missing from the policy
            // ("no identity-based policy allows ... StartBrowserSession") rather than as a
            // resource mismatch, which points the search at the action list instead of here.
            // The account-scoped wildcard stays alongside it: session-scoped actions authorise
            // against resources created under this account, and it is what a custom browser
            // would need if AGENTCORE_BROWSER_IDENTIFIER is ever pointed at one.
            Map.entry("AgentCoreBrowserAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "bedrock-agentcore:StartBrowserSession",
                            "bedrock-agentcore:StopBrowserSession",
                            "bedrock-agentcore:GetBrowserSession",
                            "bedrock-agentcore:ListBrowserSessions",
                            "bedrock-agentcore:UpdateBrowserStream",
                            "bedrock-agentcore:ConnectBrowserAutomationStream",
                            "bedrock-agentcore:ConnectBrowserLiveViewStream"))
                        .resources(List.of(
                            "arn:aws:bedrock-agentcore:" + getRegion() + ":aws:browser/aws.browser.v1",
                            "arn:aws:bedrock-agentcore:" + getRegion() + ":" + getAccount()
                                + ":browser/*"))
                        .build()))
                .build()),
            Map.entry("CloudWatchLogs", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "logs:CreateLogGroup",
                            "logs:CreateLogStream",
                            "logs:PutLogEvents"))
                        .resources(List.of("arn:aws:logs:" + getRegion() + ":" + getAccount()
                            + ":log-group:/aws/bedrock-agentcore/runtimes/*:*"))
                        .build(),
                    // UNIFIED_TRACES_DESTINATION_ENABLED sends each agent's spans to its own
                    // log group instead of the shared aws/spans one. AgentCore does that by
                    // attaching a resource policy granting X-Ray write access, using the
                    // agent's execution role - so the role has to be allowed to attach it.
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of("logs:PutResourcePolicy", "logs:DescribeLogGroups"))
                        .resources(List.of("arn:aws:logs:" + getRegion() + ":" + getAccount()
                            + ":log-group:/aws/bedrock-agentcore/runtimes/*"))
                        .build()))
                .build()),
            Map.entry("CognitoAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of("cognito-idp:AdminGetUser"))
                        .resources(List.of(userPool.getUserPoolArn()))
                        .build()))
                .build()),
            Map.entry("ECRAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "ecr:GetAuthorizationToken",
                            "ecr:BatchCheckLayerAvailability",
                            "ecr:GetDownloadUrlForLayer",
                            "ecr:BatchGetImage"))
                        .resources(List.of(
                            "arn:aws:ecr:" + getRegion() + ":" + getAccount() + ":repository/*"))
                        .build(),
                    // GetAuthorizationToken requires * resource
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of("ecr:GetAuthorizationToken"))
                        .resources(List.of("*"))
                        .build()))
                .build()),
            Map.entry("SSMParameterAccess", PolicyDocument.Builder.create()
                .statements(List.of(
                    PolicyStatement.Builder.create()
                        .effect(Effect.ALLOW)
                        .actions(List.of(
                            "ssm:GetParameter",
                            "ssm:GetParameters"))
                        .resources(List.of("arn:aws:ssm:" + getRegion() + ":" + getAccount()
                            + ":parameter/" + getStackName() + "/*"))
                        .build()))
                .build())))
        .build();

    // CDK-nag suppressions
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/CustomerSupportAgentExecutionRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("Legitimate wildcards in inline policies: Bedrock models for experimentation, agent"
                + " runtime scoped to cust_support_ prefix, CloudWatch logs scoped to AgentCore runtimes,"
                + " workload identity scoped to directory, ECR repositories scoped to account, SSM"
                + " parameters scoped to stack, prompt versions scoped to the one prompt this stack"
                + " owns, policy engines because the engine id is only known once the gateway custom"
                + " resource has created it, the order management gateway because the service"
                + " appends a suffix to the name it is created with, browsers because a browser"
                + " session's resource id is generated per session and is not known here, and ECR"
                + " GetAuthorizationToken requires * per AWS service requirements")
            .appliesTo(List.of(
                // Versions of one prompt, not any prompt: the wildcard is the version suffix on
                // that prompt's own ARN. Pinning it to the deployed version instead would leave
                // a container that restarts mid-deployment reading a version it may no longer
                // be allowed to read.
                "Resource::<SupervisorSystemPrompt7D2BE0CA.Arn>:*",
                "Resource::arn:aws:bedrock:<AWS::Region>::foundation-model/*",
                "Resource::arn:aws:bedrock:*::foundation-model/*",
                "Resource::arn:aws:bedrock:*:<AWS::AccountId>:inference-profile/*",
                "Resource::arn:aws:bedrock-agentcore:<AWS::Region>:<AWS::AccountId>:agent-runtime/cust_support_*",
                "Resource::arn:aws:bedrock-agentcore:<AWS::Region>:<AWS::AccountId>:policy-engine/*",
                "Resource::arn:aws:bedrock-agentcore:<AWS::Region>:<AWS::AccountId>:gateway/order-management-gateway-*",
                "Resource::arn:aws:bedrock-agentcore:<AWS::Region>:<AWS::AccountId>:browser/*",
                "Resource::arn:aws:logs:<AWS::Region>:<AWS::AccountId>:log-group:/aws/bedrock-agentcore/runtimes/*:*",
                "Resource::arn:aws:logs:<AWS::Region>:<AWS::AccountId>:log-group:/aws/bedrock-agentcore/runtimes/*",
                "Resource::arn:aws:bedrock-agentcore:<AWS::Region>:<AWS::AccountId>:workload-identity-directory/default/workload-identity/*",
                "Resource::arn:aws:ecr:<AWS::Region>:<AWS::AccountId>:repository/*",
                "Resource::arn:aws:ssm:<AWS::Region>:<AWS::AccountId>:parameter/CustomerSupportAssistantStack/*",
                "Action::ecr:GetAuthorizationToken"))
            .build()));

    // Build and push supervisor agent container to ECR.
    // Either Dockerfile is a multi-stage build that runs Maven inside the build stage, so no
    // host-side `mvn package` is needed before `cdk deploy`.
    DockerImageAsset supervisorAgentImage =
        AgentImage.builder(this, "SupervisorAgentImage", "../agents/supervisor-agent")
            // Honour .dockerignore when hashing the asset, so a stale local target/ directory
            // or unrelated files do not change the image tag
            .ignoreMode(IgnoreMode.DOCKER)
            .build();

    // Define agent runtime name for consistent use across resources
    String agentRuntimeName = "customer_support_supervisor";

    // Define parameter names for consistent use
    String personalizationRuntimeIdParameterName =
        "/" + getStackName() + "/personalization-agent/runtime-id";
    String orderManagementRuntimeIdParameterName =
        "/" + getStackName() + "/order-management-agent/runtime-id";
    String productRecommendationRuntimeIdParameterName =
        "/" + getStackName() + "/product-recommendation-agent/runtime-id";
    String troubleshootingRuntimeIdParameterName =
        "/" + getStackName() + "/troubleshooting-agent/runtime-id";
    String browserRuntimeIdParameterName = getBrowserRuntimeIdParameterName();

    // Shared workload name parameter used by all agent client tools
    StringParameter workloadNameParameter = StringParameter.Builder.create(this, "AgentWorkloadNameParameter")
        .parameterName("/" + getStackName() + "/agent-workload-name")
        .stringValue(agentRuntimeName) // Supervisor agent's workload identity
        .description("Workload name for Customer Support supervisor agent")
        .tier(ParameterTier.STANDARD)
        .build();

    // Native L1 Construct for Supervisor Agent Runtime - MIGRATED FROM CUSTOM RESOURCE
    CfnRuntime supervisorAgentRuntime = CfnRuntime.Builder.create(this, "SupervisorAgentRuntime")
        .agentRuntimeName(agentRuntimeName)
        .agentRuntimeArtifact(CfnRuntime.AgentRuntimeArtifactProperty.builder()
            .containerConfiguration(CfnRuntime.ContainerConfigurationProperty.builder()
                .containerUri(supervisorAgentImage.getImageUri())
                .build())
            .build())
        .roleArn(agentExecutionRole.getRoleArn())
        .description("Customer Support Supervisor Agent Runtime with Cognito JWT Authentication")
        .networkConfiguration(CfnRuntime.NetworkConfigurationProperty.builder()
            .networkMode("PUBLIC")
            .build())
        // JWT Authentication Configuration using Cognito as OIDC provider
        .authorizerConfiguration(CfnRuntime.AuthorizerConfigurationProperty.builder()
            .customJwtAuthorizer(CfnRuntime.CustomJWTAuthorizerConfigurationProperty.builder()
                .discoveryUrl("https://cognito-idp." + getRegion() + ".amazonaws.com/"
                    + userPool.getUserPoolId() + "/.well-known/openid-configuration")
                .allowedClients(List.of(userPoolClient.getUserPoolClientId()))
                .build())
            .build())
        // The JWT authorizer above consumes the inbound Authorization header, so the runtime
        // only re-exposes it to the container when it is allowlisted here. Without this the
        // supervisor's sub-agent tools have no bearer token to forward and fail to
        // authenticate as the customer.
        .requestHeaderConfiguration(CfnRuntime.RequestHeaderConfigurationProperty.builder()
            .requestHeaderAllowlist(List.of("Authorization"))
            .build())
        // Environment variables for agent-to-agent communication
        .environmentVariables(Json.ordered(
            Map.entry("LOG_LEVEL", "DEBUG"), // Set to DEBUG for detailed logging
            // Observability. AgentCore injects the OTLP endpoint and the CloudWatch routing
            // headers into the container itself; application.yaml maps them onto Spring
            // Boot's own OpenTelemetry properties, so only the three settings AgentCore
            // cannot infer are set here.
            Map.entry("AGENT_OBSERVABILITY_ENABLED", "true"),
            // Sends spans to this agent's own log group rather than the shared aws/spans one,
            // keeping logs and spans for one agent together. It has to be a literal: the log
            // group name contains the runtime id, and referencing an attribute of this
            // runtime from its own properties is a circular reference CloudFormation rejects.
            Map.entry("UNIFIED_TRACES_DESTINATION_ENABLED", "true"),
            Map.entry("MEMORY_ID", memory.getAttrMemoryId()),
            // Lets the supervisor read the three strategies above, not just write the events
            // they are extracted from. It reads them by asking the memory what strategies it
            // has, so the ids and namespaces stay the memory's to define and this stays true
            // if a strategy is added. Only the supervisor gets it: the sub-agents contribute
            // events and rely on the supervisor for cross-session context.
            Map.entry("MEMORY_LONG_TERM_AUTO_DISCOVERY", "true"),
            Map.entry("AGENT_WORKLOAD_NAME", agentRuntimeName),
            Map.entry("ORCHESTRATOR_STACK_NAME", getStackName()),
            Map.entry("AWS_REGION", getRegion()),
            Map.entry("USER_POOL_ID", userPool.getUserPoolId()),
            // Guardrail applied to every model call made by this runtime
            Map.entry("BEDROCK_GUARDRAIL_ID", guardrail.getGuardrailId()),
            Map.entry("BEDROCK_GUARDRAIL_VERSION", guardrail.getGuardrailVersion()),
            // The model this runtime invokes; see BedrockModels for how to override it.
            Map.entry("BEDROCK_MODEL_ID", BedrockModels.supervisorModelId()),
            // System prompt this runtime retrieves from Bedrock Prompt Management at startup.
            // The version is the pinned snapshot rather than DRAFT, so a prompt edited in the
            // console does not change what a deployed runtime says until the stack redeploys.
            Map.entry("BEDROCK_PROMPT_ID", systemPrompt.getPromptId()),
            Map.entry("BEDROCK_PROMPT_VERSION", systemPrompt.getPromptVersion()),
            // SSM Parameter names for subagent runtime IDs
            Map.entry("PERSONALIZATION_AGENT_RUNTIME_ID_PARAM", personalizationRuntimeIdParameterName),
            Map.entry("ORDER_MANAGEMENT_AGENT_RUNTIME_ID_PARAM", orderManagementRuntimeIdParameterName),
            Map.entry("PRODUCT_RECOMMENDATION_AGENT_RUNTIME_ID_PARAM",
                productRecommendationRuntimeIdParameterName),
            Map.entry("TROUBLESHOOTING_AGENT_RUNTIME_ID_PARAM", troubleshootingRuntimeIdParameterName),
            Map.entry("BROWSER_AGENT_RUNTIME_ID_PARAM", browserRuntimeIdParameterName)))
        .build();

    // The agent runtime depends on memory being available for conversation context
    supervisorAgentRuntime.getNode().addDependency(memory);

    // Ensure the agent runtime is created after the execution role is ready
    supervisorAgentRuntime.getNode().addDependency(agentExecutionRole);

    // Ensure the agent runtime is created after the container image is built and pushed
    supervisorAgentRuntime.getNode().addDependency(supervisorAgentImage);

    // Grant the agent execution role permission to read workload name parameter
    workloadNameParameter.grantRead(agentExecutionRole);

    // Published through Parameter Store rather than as exports. Editing the guardrail replaces
    // its version, and CloudFormation refuses to change an export another stack imports - so
    // behind an export, the guardrail could not be edited once the agent stacks were deployed.
    StringParameter.Builder.create(this, "GuardrailIdParameter")
        .parameterName(getGuardrailIdParameterName())
        .stringValue(guardrail.getGuardrailId())
        .description("ID of the guardrail the agent stacks pass to their runtimes")
        .tier(ParameterTier.STANDARD)
        .build();

    StringParameter.Builder.create(this, "GuardrailVersionParameter")
        .parameterName(getGuardrailVersionParameterName())
        .stringValue(guardrail.getGuardrailVersion())
        .description("Pinned version of the guardrail the agent stacks pass to their runtimes")
        .tier(ParameterTier.STANDARD)
        .build();

    // Guardrail outputs, for finding it in the console from the stack alone.
    CfnOutput.Builder.create(this, "GuardrailArn")
        .value(guardrail.getGuardrailArn())
        .description("ARN of the customer support guardrail")
        .build();

    CfnOutput.Builder.create(this, "GuardrailId")
        .value(guardrail.getGuardrailId())
        .description("ID of the customer support guardrail applied to "
            + BedrockModels.agentModelId())
        .build();

    CfnOutput.Builder.create(this, "GuardrailVersion")
        .value(guardrail.getGuardrailVersion())
        .description("Pinned version of the customer support guardrail")
        .build();

    // System prompt outputs. Only the supervisor reads this prompt, so neither is exported;
    // they are here so the deployed prompt can be found in the console from the stack alone.
    CfnOutput.Builder.create(this, "SupervisorSystemPromptArn")
        .value(systemPrompt.getPromptArn())
        .description("ARN of the supervisor agent's system prompt in Bedrock Prompt Management")
        .build();

    CfnOutput.Builder.create(this, "SupervisorSystemPromptVersion")
        .value(systemPrompt.getPromptVersion())
        .description("Pinned version of the supervisor agent's system prompt")
        .build();

    // Output the execution role ARN
    CfnOutput.Builder.create(this, "AgentExecutionRoleArn")
        .value(agentExecutionRole.getRoleArn())
        .description("Execution Role ARN for Customer Support Agents")
        .exportName("CustomerSupportAssistantStack-AgentExecutionRoleArn")
        .build();

    // Authentication monitoring alarms
    Alarm.Builder.create(this, "AuthFailureAlarm")
        .alarmName("customer-support-auth-failures")
        .alarmDescription("Alert on high authentication failure rate")
        .metric(Metric.Builder.create()
            .namespace("AWS/Cognito")
            .metricName("SignInSuccesses")
            .dimensionsMap(Json.ordered(
                Map.entry("UserPool", userPool.getUserPoolId()),
                Map.entry("UserPoolClient", userPoolClient.getUserPoolClientId())))
            .statistic("Sum")
            .period(Duration.minutes(5))
            .build())
        .threshold(10)
        .evaluationPeriods(2)
        .treatMissingData(TreatMissingData.NOT_BREACHING)
        .comparisonOperator(ComparisonOperator.LESS_THAN_THRESHOLD)
        .build();

    Alarm.Builder.create(this, "SuspiciousLoginAlarm")
        .alarmName("customer-support-suspicious-logins")
        .alarmDescription("Alert on suspicious login patterns")
        .metric(Metric.Builder.create()
            .namespace("AWS/Cognito")
            .metricName("CompromisedCredentialsRisk")
            .dimensionsMap(Map.of("UserPool", userPool.getUserPoolId()))
            .statistic("Sum")
            .period(Duration.minutes(5))
            .build())
        .threshold(1)
        .evaluationPeriods(1)
        .treatMissingData(TreatMissingData.NOT_BREACHING)
        .build();

    // CloudWatch Alarms are configured without SNS actions for basic monitoring

    // Output agent deployment information - MIGRATED TO L1 CONSTRUCT
    // Preserving existing output names and adding L1 construct specific attributes
    CfnOutput.Builder.create(this, "SupervisorAgentRuntimeArn")
        .value(supervisorAgentRuntime.getAttrAgentRuntimeArn())
        .description("ARN of the deployed Supervisor Agent Runtime (L1 construct)")
        .exportName("CustomerSupportAssistantStack-SupervisorRuntimeArn")
        .build();

    CfnOutput.Builder.create(this, "SupervisorAgentRuntimeId")
        .value(supervisorAgentRuntime.getAttrAgentRuntimeId())
        .description("ID of the deployed Supervisor Agent Runtime (L1 construct)")
        .build();

    // Additional L1 construct attributes for comprehensive monitoring and integration
    CfnOutput.Builder.create(this, "SupervisorAgentRuntimeName")
        .value(supervisorAgentRuntime.getAgentRuntimeName())
        .description("Name of the deployed Supervisor Agent Runtime")
        .build();

    // The models the agents were deployed with, for the frontend to show. Both come from the same
    // synth that sets each runtime's BEDROCK_MODEL_ID, so they describe what is actually invoked.
    CfnOutput.Builder.create(this, "SupervisorModelId")
        .value(BedrockModels.supervisorModelId())
        .description("Bedrock model the supervisor agent invokes")
        .build();

    CfnOutput.Builder.create(this, "AgentModelId")
        .value(BedrockModels.agentModelId())
        .description("Bedrock model the specialist agents invoke")
        .build();

    // Note: CfnRuntime doesn't expose status attribute, only ARN and ID are available
    // This is expected behavior for L1 constructs which expose minimal attributes

    // Output container image URI for reference and debugging
    CfnOutput.Builder.create(this, "SupervisorAgentImageUri")
        .value(supervisorAgentImage.getImageUri())
        .description("Container image URI used by Supervisor Agent Runtime")
        .build();

    // Output resource dependency information for validation
    CfnOutput.Builder.create(this, "ResourceDependencyValidation")
        .value("Memory:" + memory.getAttrMemoryId()
            + ",Runtime:" + supervisorAgentRuntime.getAttrAgentRuntimeId()
            + ",Role:" + agentExecutionRole.getRoleArn())
        .description("Validation string showing proper resource dependency chain")
        .build();

    // Output summary of L1 construct migration status
    CfnOutput.Builder.create(this, "L1MigrationStatus")
        .value("COMPLETE - Agent Runtime and Memory both use native L1 constructs")
        .description("Status of L1 construct migration for monitoring and validation")
        .build();

    // Cognito User Pool outputs
    CfnOutput.Builder.create(this, "UserPoolId")
        .value(userPool.getUserPoolId())
        .description("Cognito User Pool ID for customer authentication")
        .build();

    CfnOutput.Builder.create(this, "UserPoolClientId")
        .value(userPoolClient.getUserPoolClientId())
        .description("Cognito User Pool Client ID for JWT token issuance")
        .exportName(getStackName() + "-UserPoolClientId")
        .build();

    CfnOutput.Builder.create(this, "UserPoolArn")
        .value(userPool.getUserPoolArn())
        .description("Cognito User Pool ARN for IAM policies")
        .build();

    CfnOutput.Builder.create(this, "OIDCDiscoveryUrl")
        .value("https://cognito-idp." + getRegion() + ".amazonaws.com/" + userPool.getUserPoolId()
            + "/.well-known/openid-configuration")
        .description("OIDC Discovery URL for AgentCore Identity JWT validation")
        .exportName(getStackName() + "-OIDCDiscoveryUrl")
        .build();

    CfnOutput.Builder.create(this, "UserPoolDomainUrl")
        .value("https://" + userPoolDomain.getDomainName() + ".auth." + getRegion() + ".amazoncognito.com")
        .description("Cognito Hosted UI domain URL for authentication")
        .build();

    CfnOutput.Builder.create(this, "CognitoLoginUrl")
        .value("https://" + userPoolDomain.getDomainName() + ".auth." + getRegion()
            + ".amazoncognito.com/login?client_id=" + userPoolClient.getUserPoolClientId()
            + "&response_type=code&scope=openid+email+profile"
            + "&redirect_uri=https://localhost:3000/callback")
        .description("Complete Cognito login URL for testing authentication flow")
        .build();

    // SSM Parameter outputs
    CfnOutput.Builder.create(this, "WorkloadNameParameterName")
        .value(workloadNameParameter.getParameterName())
        .description("SSM Parameter name for agent workload identity")
        .build();

    CfnOutput.Builder.create(this, "PersonalizationRuntimeIdParameterName")
        .value(personalizationRuntimeIdParameterName)
        .description("SSM Parameter name for personalization agent runtime ID")
        .exportName("CustomerSupportAssistantStack-PersonalizationRuntimeIdParameterName")
        .build();

    CfnOutput.Builder.create(this, "OrderManagementRuntimeIdParameterName")
        .value(orderManagementRuntimeIdParameterName)
        .description("SSM Parameter name for order management agent runtime ID")
        .exportName("CustomerSupportAssistantStack-OrderManagementRuntimeIdParameterName")
        .build();

    CfnOutput.Builder.create(this, "ProductRecommendationRuntimeIdParameterName")
        .value(productRecommendationRuntimeIdParameterName)
        .description("SSM Parameter name for product recommendation agent runtime ID")
        .exportName("CustomerSupportAssistantStack-ProductRecommendationRuntimeIdParameterName")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingRuntimeIdParameterName")
        .value(troubleshootingRuntimeIdParameterName)
        .description("SSM Parameter name for troubleshooting agent runtime ID")
        .exportName("CustomerSupportAssistantStack-TroubleshootingRuntimeIdParameterName")
        .build();

    // Granular CDK-nag suppressions - starting with legitimate wildcards
    // Cognito advanced security (Category 3: Demo/Development Constraints)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/CustomerSupportUserPool/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-COG3")
            .reason("Demo application uses standard Cognito security. Advanced security mode not required"
                + " for demonstration purposes")
            .build()));

    // Legitimate wildcard permissions (Category 4: Legitimate Technical Requirements)
    // ECR GetAuthorizationToken - AWS service requirement
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/CustomerSupportAgentExecutionRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("ECR GetAuthorizationToken requires wildcard resource permissions as per AWS service"
                + " design")
            .appliesTo(List.of("Action::ecr:GetAuthorizationToken", "Resource::*"))
            .build()));

    // Cognito SMS role wildcard (Category 4: Legitimate Technical Requirements)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/CustomerSupportUserPool/smsRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("Cognito SMS role requires wildcard permissions for SMS delivery across regions")
            .appliesTo(List.of("Resource::*"))
            .build()));

    // CloudWatch logs wildcard (Category 4: Legitimate Technical Requirements)
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/CustomerSupportAgentExecutionRole/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("CloudWatch logs requires wildcard permissions because AgentCore creates log groups with"
                + " unpredictable names")
            .appliesTo(List.of(
                "Action::logs:CreateLogGroup",
                "Action::logs:CreateLogStream",
                "Action::logs:PutLogEvents",
                "Resource::arn:aws:logs:*:*:*"))
            .build()));

    // Transaction Search custom resources. All three calls configure account-and-region-wide
    // settings rather than a named resource: PutResourcePolicy targets the account's log
    // resource policies, and the two X-Ray calls target the account's trace segment
    // destination and indexing rule. None of them accepts a resource ARN, so the SDK calls
    // cannot be scoped any further than *.
    for (String customResource : List.of("ResourcePolicy", "SegmentDestination", "IndexingRule")) {
      NagSuppressions.addResourceSuppressionsByPath(this,
          "/CustomerSupportAssistantStack/TransactionSearch/" + customResource
              + "/CustomResourcePolicy",
          List.of(NagPackSuppression.builder()
              .id("AwsSolutions-IAM5")
              .reason("Enabling Transaction Search configures account-wide settings; the"
                  + " underlying APIs take no resource ARN to scope to")
              .appliesTo(List.of("Resource::*"))
              .build()));
    }

    // The singleton Lambda CDK generates to run the AwsCustomResource SDK calls above. Its
    // role and runtime are CDK's to choose, not this stack's.
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/AWS679f53fac002430cb0da5b7982bd2287/ServiceRole",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK-generated Lambda requires AWSLambdaBasicExecutionRole for CloudWatch logging")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    NagSuppressions.addResourceSuppressionsByPath(this,
        "/CustomerSupportAssistantStack/AWS679f53fac002430cb0da5b7982bd2287/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("CDK-managed Lambda function runtime is controlled by CDK version, not user code")
            .build()));
  }
}
