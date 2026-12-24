package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;

/**
 * Every AgentCore Runtime the deployment declares.
 *
 * <p>
 * The order is the order the check reports them in: the supervisor first, then the sub-agents
 * it delegates to.
 */
public enum ExpectedRuntime {

    SUPERVISOR("Supervisor", StackOutput.SUPERVISOR_RUNTIME),
    ORDER_MANAGEMENT("Order Management", StackOutput.ORDER_MANAGEMENT_RUNTIME),
    PERSONALIZATION("Personalization", StackOutput.PERSONALIZATION_RUNTIME),
    PRODUCT_RECOMMENDATION("Product Recommendation", StackOutput.PRODUCT_RECOMMENDATION_RUNTIME),
    TROUBLESHOOTING("Troubleshooting", StackOutput.TROUBLESHOOTING_RUNTIME),
    // Last, because the browser agent postdates the four above it. Checked exactly as they
    // are, despite its ARN being optional to harvest: a configuration that names no browser
    // runtime describes a deployment this check cannot call the browser agent in, which is
    // the same thing being reported about any of the others.
    BROWSER("Browser", StackOutput.BROWSER_RUNTIME);

    private final String label;

    private final StackOutput output;

    ExpectedRuntime(String label, StackOutput output) {
        this.label = label;
        this.output = output;
    }

    /** @return how the check names this runtime in its output and its issues */
    public String label() {
        return label;
    }

    /** @return the harvested configuration field holding this runtime's ARN */
    public StackOutput output() {
        return output;
    }
}
