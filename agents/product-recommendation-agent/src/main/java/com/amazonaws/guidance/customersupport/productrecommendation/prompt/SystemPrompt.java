package com.amazonaws.guidance.customersupport.productrecommendation.prompt;

/**
 * The instructions the model is given ahead of the caller's own words.
 *
 * <p>
 * The wording itself is not here and not anywhere else in this agent: it lives in Bedrock
 * Prompt Management, deployed by the CDK stack that owns this agent. This interface is the seam
 * that keeps the agent free of both the wording and of how it is fetched, so a test can drive
 * the agent with a one-line prompt and never reach AWS.
 */
@FunctionalInterface
public interface SystemPrompt {

    /** @return the system prompt, the same for every request: this agent's names no customer */
    String text();
}
