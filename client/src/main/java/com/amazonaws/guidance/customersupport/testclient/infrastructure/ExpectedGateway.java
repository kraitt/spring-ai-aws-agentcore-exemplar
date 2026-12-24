package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;

import java.util.List;

/**
 * Every Gateway the deployment declares, and the targets each one is expected to carry.
 *
 * <p>
 * The order is the order the check reports them in. The target names are the ones
 * {@code cdk/shared/gateway-provider} creates; a rename there is a deliberate change to
 * what a healthy deployment looks like, and this table is where the check learns about it.
 */
public enum ExpectedGateway {

    ORDER_MANAGEMENT("Order Management", StackOutput.ORDER_MANAGEMENT_GATEWAY, "orders", "inventory"),
    PERSONALIZATION("Personalization", StackOutput.PERSONALIZATION_GATEWAY, "customer-database", "browsing-kb"),
    PRODUCT_RECOMMENDATION_SPONSORED("Product Recommendation (Sponsored)",
            StackOutput.PRODUCT_RECOMMENDATION_SPONSORED_GATEWAY, "sponsored-products"),
    PRODUCT_RECOMMENDATION_ORGANIC("Product Recommendation (Organic)",
            StackOutput.PRODUCT_RECOMMENDATION_ORGANIC_GATEWAY, "organic-products"),
    TROUBLESHOOTING("Troubleshooting", StackOutput.TROUBLESHOOTING_GATEWAY, "kb-query");

    private final String label;

    private final StackOutput output;

    private final List<String> expectedTargets;

    ExpectedGateway(String label, StackOutput output, String... expectedTargets) {
        this.label = label;
        this.output = output;
        this.expectedTargets = List.of(expectedTargets);
    }

    /** @return how the check names this gateway in its output and its issues */
    public String label() {
        return label;
    }

    /** @return the harvested configuration field holding this gateway's id */
    public StackOutput output() {
        return output;
    }

    /** @return the targets this gateway must carry to be considered healthy */
    public List<String> expectedTargets() {
        return expectedTargets;
    }
}
