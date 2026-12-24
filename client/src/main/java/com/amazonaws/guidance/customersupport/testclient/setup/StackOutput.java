package com.amazonaws.guidance.customersupport.testclient.setup;

import java.util.Arrays;
import java.util.List;

/**
 * Every CloudFormation output the setup step harvests, and where each one lands.
 *
 * <p>
 * The stack-to-output mapping, the required-field list and the labels the summary prints are
 * one table rather than three, because kept apart they drift apart. Each constant carries the
 * stack to query, the output to read, the key to write, whether the run fails without it, and
 * how the summary names it.
 */
public enum StackOutput {

    SUPERVISOR_RUNTIME("CustomerSupportAssistantStack", "SupervisorAgentRuntimeArn", "supervisor_runtime_arn",
            Group.RUNTIMES, "Supervisor", true),
    ORDER_MANAGEMENT_RUNTIME("OrderManagementAgentStack", "OrderManagementAgentRuntimeArn", "order_mgmt_runtime_arn",
            Group.RUNTIMES, "Order Management", true),
    PERSONALIZATION_RUNTIME("PersonalizationAgentStack", "PersonalizationAgentRuntimeArn",
            "personalization_runtime_arn", Group.RUNTIMES, "Personalization", true),
    PRODUCT_RECOMMENDATION_RUNTIME("ProductRecommendationAgentStack", "ProductRecommendationAgentRuntimeArn",
            "product_recommendation_runtime_arn", Group.RUNTIMES, "Product Recommendation", true),
    TROUBLESHOOTING_RUNTIME("TroubleshootingAgentStack", "TroubleshootingAgentRuntimeArn",
            "troubleshooting_runtime_arn", Group.RUNTIMES, "Troubleshooting", true),
    // Reported but not required, unlike the four runtimes above. A deployment that predates
    // this agent has no BrowserAgentStack to read, and making it required would fail the whole
    // harvest -- leaving every other check unrunnable over one agent that is not there yet.
    // Not required to harvest is not the same as not checked: the checks that need this
    // runtime -- --verify-runtimes, --verify-browser, --verify-delegation -- each fail on its
    // absence, which is where that failure means something.
    BROWSER_RUNTIME("BrowserAgentStack", "BrowserAgentRuntimeArn", "browser_runtime_arn", Group.RUNTIMES, "Browser",
            false),

    ORDER_MANAGEMENT_GATEWAY("OrderManagementAgentStack", "GatewayId", "order_mgmt_gateway_id", Group.GATEWAYS,
            "Order Management", true),
    PERSONALIZATION_GATEWAY("PersonalizationAgentStack", "GatewayId", "personalization_gateway_id", Group.GATEWAYS,
            "Personalization", true),
    // The two product gateways are reported but not required: the stack splits sponsored from
    // organic results, and a deployment without either is still usable for every other
    // scenario.
    PRODUCT_RECOMMENDATION_SPONSORED_GATEWAY("ProductRecommendationAgentStack", "SponsoredGatewayId",
            "product_recommendation_sponsored_gateway_id", Group.GATEWAYS, "Product (Sponsored)", false),
    PRODUCT_RECOMMENDATION_ORGANIC_GATEWAY("ProductRecommendationAgentStack", "OrganicGatewayId",
            "product_recommendation_organic_gateway_id", Group.GATEWAYS, "Product (Organic)", false),
    TROUBLESHOOTING_GATEWAY("TroubleshootingAgentStack", "GatewayId", "troubleshooting_gateway_id", Group.GATEWAYS,
            "Troubleshooting", true),

    PERSONALIZATION_KNOWLEDGE_BASE("KnowledgeBaseStack", "PersonalizationKnowledgeBaseId", "kb_id",
            Group.KNOWLEDGE_BASES, "Personalization", true),
    TROUBLESHOOTING_KNOWLEDGE_BASE("KnowledgeBaseStack", "TroubleshootingKnowledgeBaseId", "troubleshooting_kb_id",
            Group.KNOWLEDGE_BASES, "Troubleshooting", true),

    COGNITO_USER_POOL("CustomerSupportAssistantStack", "UserPoolId", "cognito_user_pool_id", Group.COGNITO, "User Pool",
            true),
    COGNITO_CLIENT("CustomerSupportAssistantStack", "UserPoolClientId", "cognito_client_id", Group.COGNITO, "Client ID",
            true),

    MEMORY("CustomerSupportAssistantStack", "MemoryId", "memory_id", Group.MEMORY, "Memory ID", true);

    /**
     * @return every stack named here, each once, in the order the outputs above declare them.
     * The setup step and the stack check both work stack by stack rather than output by
     * output, and taking the list from this table is what stops the two from drifting apart
     * -- or from a seventh stack being deployed and checked by neither
     */
    public static List<String> stackNames() {
        return Arrays.stream(values()).map(StackOutput::stackName).distinct().toList();
    }

    /** The headings the summary prints, in the order it prints them. */
    public enum Group {

        RUNTIMES("Runtimes"), GATEWAYS("Gateways"), KNOWLEDGE_BASES("Knowledge Bases"), COGNITO("Cognito"),
        MEMORY("Memory");

        private final String heading;

        Group(String heading) {
            this.heading = heading;
        }

        public String heading() {
            return heading;
        }
    }

    private final String stackName;

    private final String outputKey;

    private final String configKey;

    private final Group group;

    private final String label;

    private final boolean required;

    StackOutput(String stackName, String outputKey, String configKey, Group group, String label, boolean required) {
        this.stackName = stackName;
        this.outputKey = outputKey;
        this.configKey = configKey;
        this.group = group;
        this.label = label;
        this.required = required;
    }

    public String stackName() {
        return stackName;
    }

    public String outputKey() {
        return outputKey;
    }

    /** @return the field name this output takes in {@code test-config.json} */
    public String configKey() {
        return configKey;
    }

    public Group group() {
        return group;
    }

    /** @return how the configuration summary names this output within its group */
    public String label() {
        return label;
    }

    /** @return whether setup fails when this output is absent */
    public boolean required() {
        return required;
    }
}
