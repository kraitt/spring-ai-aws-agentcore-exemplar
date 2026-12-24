package com.amazonaws.guidance.customersupport.frontend.testsupport;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;

import java.util.Optional;

/**
 * Builds the deployment outputs the memory tests address, so that each of them names only the
 * one value it is about.
 *
 * <p>
 * The classes under test take the whole outputs record rather than a memory id, because a
 * second constructor taking the id would leave Spring with two candidates and fail on startup.
 * This keeps that decision from making every test say the same three irrelevant strings.
 */
public final class TestDeploymentOutputs {

    private static final String REGION = "eu-west-1";

    private static final String CLIENT_ID = "client-1";

    private static final String RUNTIME_ARN = "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-1";

    private TestDeploymentOutputs() {
    }

    /** @param memoryId the memory the deployment has */
    public static DeploymentOutputs withMemory(String memoryId) {
        return new DeploymentOutputs(REGION, CLIENT_ID, RUNTIME_ARN, Optional.of(memoryId), Optional.empty(),
                Optional.empty());
    }

    /** @return outputs for a deployment that has no AgentCore Memory */
    public static DeploymentOutputs withoutMemory() {
        return new DeploymentOutputs(REGION, CLIENT_ID, RUNTIME_ARN, Optional.empty(), Optional.empty(),
                Optional.empty());
    }

}
