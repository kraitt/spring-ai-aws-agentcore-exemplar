package com.amazonaws.guidance.customersupport.testclient.setup;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudformation.CloudFormationClient;
import software.amazon.awssdk.services.cloudformation.model.CloudFormationException;
import software.amazon.awssdk.services.cloudformation.model.DescribeStacksRequest;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reads stack outputs from CloudFormation. */
public class CloudFormationStackOutputs implements StackOutputSource, AutoCloseable {

    private final CloudFormationClient client;

    public CloudFormationStackOutputs(CloudFormationClient client) {
        this.client = client;
    }

    /**
     * @param region the region the stacks are deployed in
     * @param profile the named credentials profile to use, null or blank for the default
     * chain
     * @return a reader the caller must close
     */
    public static CloudFormationStackOutputs forRegion(String region, String profile) {
        var builder = CloudFormationClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CloudFormationStackOutputs(builder.build());
    }

    @Override
    public Map<String, String> outputsFor(String stackName) {
        try {
            var stacks = client.describeStacks(DescribeStacksRequest.builder().stackName(stackName).build()).stacks();
            if (stacks.isEmpty()) {
                throw new SetupException("Stack %s not found".formatted(stackName));
            }
            var outputs = new LinkedHashMap<String, String>();
            for (var output : stacks.getFirst().outputs()) {
                outputs.put(output.outputKey(), output.outputValue());
            }
            return outputs;
        }
        catch (CloudFormationException ex) {
            throw new SetupException("Failed to query stack %s: %s".formatted(stackName, describe(ex)), ex);
        }
    }

    /**
     * @param ex the exception CloudFormation raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never reached the SDK's unmarshaller, and an NPE here would abort the
     * whole run rather than skipping the one stack
     */
    private static String describe(CloudFormationException ex) {
        var details = ex.awsErrorDetails();
        if (details != null && details.errorMessage() != null) {
            return details.errorMessage();
        }
        return ex.getMessage();
    }

    @Override
    public void close() {
        client.close();
    }
}
