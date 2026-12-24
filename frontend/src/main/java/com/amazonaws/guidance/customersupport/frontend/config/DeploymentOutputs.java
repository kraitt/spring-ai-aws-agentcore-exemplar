package com.amazonaws.guidance.customersupport.frontend.config;

import java.util.Optional;

/**
 * The deployed values this application addresses: which region to talk to, which app client to
 * authenticate against, which runtime to invoke, which memory resource to read, and which
 * Bedrock models to name in the interface.
 *
 * @param region the region the user pool and the supervisor runtime are deployed in
 * @param userPoolClientId the app client {@code InitiateAuth} is called with. It has no client
 * secret, so no {@code SECRET_HASH} is computed
 * @param supervisorRuntimeArn the supervisor's AgentCore runtime
 * @param memoryId the AgentCore Memory the supervisor files its events under, empty when the
 * deployment has none. Optional, because signing in and holding a conversation do not depend on
 * it: a missing one is reported by the memory endpoint rather than stopping the application from
 * starting
 * @param supervisorModelId the Bedrock model the supervisor invokes, empty when the outputs file
 * predates it being recorded. Only ever displayed
 * @param agentModelId the Bedrock model the specialist agents invoke, empty likewise
 */
public record DeploymentOutputs(String region, String userPoolClientId, String supervisorRuntimeArn,
        Optional<String> memoryId, Optional<String> supervisorModelId, Optional<String> agentModelId) {
}
