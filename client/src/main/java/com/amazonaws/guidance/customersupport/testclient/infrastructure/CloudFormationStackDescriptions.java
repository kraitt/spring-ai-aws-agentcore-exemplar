package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudformation.CloudFormationClient;
import software.amazon.awssdk.services.cloudformation.model.CloudFormationException;

import java.util.Optional;

/**
 * Describes stacks through CloudFormation.
 *
 * <p>
 * Separate from {@code CloudFormationStackOutputs}, which the setup step reads outputs
 * through: that one skips a stack it cannot read, because a half-deployed environment should
 * still yield as much configuration as it has, whereas here a stack that is absent or
 * unreadable is the whole point of the check.
 */
public class CloudFormationStackDescriptions implements StackDescriptions {

    /**
     * What CloudFormation answers with when a stack does not exist -- there is no
     * ResourceNotFoundException on DescribeStacks, only this error code on an otherwise
     * ordinary exception.
     */
    private static final String STACK_ABSENT_ERROR_CODE = "ValidationError";

    private final CloudFormationClient client;

    public CloudFormationStackDescriptions(CloudFormationClient client) {
        this.client = client;
    }

    /**
     * @param region the region the stacks are deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    public static CloudFormationStackDescriptions forRegion(String region, String profile) {
        var builder = CloudFormationClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CloudFormationStackDescriptions(builder.build());
    }

    @Override
    public Optional<String> describeStatus(String stackName) {
        try {
            var stacks = client.describeStacks(request -> request.stackName(stackName)).stacks();
            // Naming one stack yields that stack or an error, so an empty list would mean
            // CloudFormation answered with something this code does not understand; treating
            // it as absent says more than an IndexOutOfBoundsException would.
            return stacks.isEmpty() ? Optional.empty() : Optional.of(stacks.getFirst().stackStatusAsString());
        }
        catch (CloudFormationException ex) {
            if (isStackAbsent(ex)) {
                return Optional.empty();
            }
            throw new ResourceLookupException(describe(ex), ex);
        }
    }

    /**
     * @param ex the exception CloudFormation raised
     * @return whether it says the stack is not there, as opposed to anything else that can go
     * wrong with a DescribeStacks call
     */
    private static boolean isStackAbsent(CloudFormationException ex) {
        var details = ex.awsErrorDetails();
        return details != null && STACK_ABSENT_ERROR_CODE.equals(details.errorCode());
    }

    /**
     * @param ex the exception CloudFormation raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and an NPE here would abort
     * the run rather than reporting the one stack as unchecked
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
