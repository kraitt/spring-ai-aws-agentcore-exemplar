package com.amazonaws.guidance.customersupport;

import io.github.cdklabs.cdknag.AwsSolutionsChecks;
import software.amazon.awscdk.App;
import software.amazon.awscdk.Aspects;
import software.amazon.awscdk.Fn;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.Tags;

public final class CustomerSupportAssistantApp {

  private CustomerSupportAssistantApp() {
  }

  public static void main(final String[] args) {
    App app = new App();
    Tags.of(app).add(AgentStackProps.STACK_TAG, resolveStackTagValue(app));

    // Add CDK-nag AwsSolutions Pack with verbose logging
    Aspects.of(app).add(AwsSolutionsChecks.Builder.create().verbose(true).build());

    // Deploy Knowledge Base stack first (other stacks will import its outputs)
    KnowledgeBaseStack knowledgeBaseStack = new KnowledgeBaseStack(app, "KnowledgeBaseStack",
        KnowledgeBaseStackProps.builder()
                .description("Cloud formation stack for AWS Knowledge base")
            .environment("dev")
            .build());

    // Main AgentCore stack
    CustomerSupportAssistantStack mainStack = new CustomerSupportAssistantStack(app,
        "CustomerSupportAssistantStack", StackProps.builder()
            .description(
                "Reference implementation for Multi-agent orchestration system with Spring AI on Amazon Bedrock AgentCore")
            .build());

    // Personalization Agent stack (uses shared resources from main stack)
    PersonalizationAgentStack personalizationStack = new PersonalizationAgentStack(app,
        "PersonalizationAgentStack", AgentStackProps.builder()
            .description("Cloud formation stack for Personalization specialist agent")
            .orchestratorStackName("CustomerSupportAssistantStack")
            .memoryId(Fn.importValue("CustomerSupportAssistantStack-MemoryId"))
            .executionRoleArn(Fn.importValue("CustomerSupportAssistantStack-AgentExecutionRoleArn"))
            .cognitoDiscoveryUrl(Fn.importValue("CustomerSupportAssistantStack-OIDCDiscoveryUrl"))
            .cognitoClientId(Fn.importValue("CustomerSupportAssistantStack-UserPoolClientId"))
            .guardrailIdParameterName(mainStack.getGuardrailIdParameterName())
            .guardrailVersionParameterName(mainStack.getGuardrailVersionParameterName())
            .knowledgeBaseId(
                knowledgeBaseStack.getPersonalizationKnowledgeBase().getAttrKnowledgeBaseId())
            .runtimeIdParameterName(mainStack.getPersonalizationRuntimeIdParameterName())
            .build());

    // Order Management Agent stack (uses shared resources from main stack)
    OrderManagementAgentStack orderManagementStack = new OrderManagementAgentStack(app,
        "OrderManagementAgentStack", AgentStackProps.builder()
            .description("Cloud formation stack for Order management specialist agent")
            .orchestratorStackName("CustomerSupportAssistantStack")
            .executionRoleArn(Fn.importValue("CustomerSupportAssistantStack-AgentExecutionRoleArn"))
            .cognitoDiscoveryUrl(Fn.importValue("CustomerSupportAssistantStack-OIDCDiscoveryUrl"))
            .cognitoClientId(Fn.importValue("CustomerSupportAssistantStack-UserPoolClientId"))
            .guardrailIdParameterName(mainStack.getGuardrailIdParameterName())
            .guardrailVersionParameterName(mainStack.getGuardrailVersionParameterName())
            .runtimeIdParameterName(mainStack.getOrderManagementRuntimeIdParameterName())
            .build());

    // Product Recommendation Agent stack (uses shared resources from main stack)
    ProductRecommendationAgentStack productRecommendationStack = new ProductRecommendationAgentStack(app,
        "ProductRecommendationAgentStack", AgentStackProps.builder()
            .description("Cloud formation stack for Product recommendation specialist agent")
            .orchestratorStackName(mainStack.getStackName())
            .memoryId(Fn.importValue("CustomerSupportAssistantStack-MemoryId"))
            .executionRoleArn(Fn.importValue("CustomerSupportAssistantStack-AgentExecutionRoleArn"))
            .cognitoDiscoveryUrl(Fn.importValue("CustomerSupportAssistantStack-OIDCDiscoveryUrl"))
            .cognitoClientId(Fn.importValue("CustomerSupportAssistantStack-UserPoolClientId"))
            .guardrailIdParameterName(mainStack.getGuardrailIdParameterName())
            .guardrailVersionParameterName(mainStack.getGuardrailVersionParameterName())
            .runtimeIdParameterName(mainStack.getProductRecommendationRuntimeIdParameterName())
            .build());

    // Troubleshooting Agent stack (uses shared resources from main stack)
    TroubleshootingAgentStack troubleshootingStack = new TroubleshootingAgentStack(app,
        "TroubleshootingAgentStack", AgentStackProps.builder()
            .description("Cloud formation stack for Troubleshooting specialist agent")
            .orchestratorStackName("CustomerSupportAssistantStack")
            .memoryId(Fn.importValue("CustomerSupportAssistantStack-MemoryId"))
            .executionRoleArn(Fn.importValue("CustomerSupportAssistantStack-AgentExecutionRoleArn"))
            .cognitoDiscoveryUrl(Fn.importValue("CustomerSupportAssistantStack-OIDCDiscoveryUrl"))
            .cognitoClientId(Fn.importValue("CustomerSupportAssistantStack-UserPoolClientId"))
            .guardrailIdParameterName(mainStack.getGuardrailIdParameterName())
            .guardrailVersionParameterName(mainStack.getGuardrailVersionParameterName())
            .knowledgeBaseId(
                knowledgeBaseStack.getTroubleshootingKnowledgeBase().getAttrKnowledgeBaseId())
            .runtimeIdParameterName(mainStack.getTroubleshootingRuntimeIdParameterName())
            .build());

    // Browser Agent stack (uses shared resources from main stack)
    //
    // Takes neither memoryId nor knowledgeBaseId: it keeps no conversation history and reads
    // no knowledge base, because a request carries the address to look up in the request
    // itself. The permissions its browser sessions need are on the shared execution role.
    BrowserAgentStack browserStack = new BrowserAgentStack(app, "BrowserAgentStack",
        AgentStackProps.builder()
            .description("Cloud formation stack for Browser specialist agent")
            .orchestratorStackName("CustomerSupportAssistantStack")
            .executionRoleArn(Fn.importValue("CustomerSupportAssistantStack-AgentExecutionRoleArn"))
            .cognitoDiscoveryUrl(Fn.importValue("CustomerSupportAssistantStack-OIDCDiscoveryUrl"))
            .cognitoClientId(Fn.importValue("CustomerSupportAssistantStack-UserPoolClientId"))
            .guardrailIdParameterName(mainStack.getGuardrailIdParameterName())
            .guardrailVersionParameterName(mainStack.getGuardrailVersionParameterName())
            .runtimeIdParameterName(mainStack.getBrowserRuntimeIdParameterName())
            .build());

    // Ensure agent stacks deploy after main stack and knowledge base stack
    personalizationStack.addDependency(mainStack);
    personalizationStack.addDependency(knowledgeBaseStack);
    orderManagementStack.addDependency(mainStack);
    productRecommendationStack.addDependency(mainStack);
    troubleshootingStack.addDependency(mainStack);
    troubleshootingStack.addDependency(knowledgeBaseStack);
    // No knowledge base dependency: this agent reads none.
    browserStack.addDependency(mainStack);

    // Last, because it covers the functions and runtimes that exist when it is called
    LogGroupCleanup.applyTo(app);

    app.synth();
  }

  /**
   * Reads the value for the {@code application} tag from the CDK context, so it can be set per
   * deployment with {@code cdk deploy -c application=<value>}. Falls back to the repository name
   * when the context key is absent or blank.
   */
  private static String resolveStackTagValue(final App app) {
    Object value = app.getNode().tryGetContext(AgentStackProps.STACK_TAG);
    if (value == null || value.toString().isBlank()) {
      return AgentStackProps.STACK_TAG_DEFAULT_VALUE;
    }
    return value.toString();
  }
}
