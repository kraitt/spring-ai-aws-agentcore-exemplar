package com.amazonaws.guidance.customersupport.testclient.setup;

import java.util.Map;

/** Reads a deployed stack's outputs, so the collector need not know about CloudFormation. */
@FunctionalInterface
public interface StackOutputSource {

    /**
     * @param stackName the stack to read
     * @return its outputs, keyed by output name; empty when the stack declares none
     * @throws SetupException when the stack is absent or cannot be queried
     */
    Map<String, String> outputsFor(String stackName);
}
