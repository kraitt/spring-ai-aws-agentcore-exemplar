package com.amazonaws.guidance.customersupport.supervisor.prompt;

/**
 * The instructions the model is given ahead of the customer's own words, with the customer
 * named.
 *
 * <p>
 * The wording itself is not here and not anywhere else in this codebase: it lives in Bedrock
 * Prompt Management, deployed by the CDK stack that owns this agent. This interface is the seam
 * that keeps the agent free of both the wording and of how it is fetched, so a test can drive
 * the agent with a one-line template and never reach AWS.
 */
@FunctionalInterface
public interface SystemPromptTemplate {

    /**
     * @param customer a phrase naming the customer the request was authenticated as, such as
     * {@code "Ada Lovelace (customer ID: CUST-1)"}
     * @return the system prompt with the customer named in it
     */
    String render(String customer);
}
