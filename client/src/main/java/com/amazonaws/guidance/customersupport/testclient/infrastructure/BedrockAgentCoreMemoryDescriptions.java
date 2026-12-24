package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.BedrockAgentCoreControlException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ResourceNotFoundException;

import java.util.Optional;

/**
 * Describes the Memory resource through the AgentCore control plane, using its
 * {@code bedrock-agentcore-control} API.
 */
public class BedrockAgentCoreMemoryDescriptions implements MemoryDescriptions {

    /** What the check prints for a field the service left unset. */
    private static final String UNKNOWN_NAME = "Unknown";

    private static final String UNKNOWN_STATUS = "UNKNOWN";

    private final BedrockAgentCoreControlClient client;

    public BedrockAgentCoreMemoryDescriptions(BedrockAgentCoreControlClient client) {
        this.client = client;
    }

    /**
     * @param region the region the memory is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    public static BedrockAgentCoreMemoryDescriptions forRegion(String region, String profile) {
        var builder = BedrockAgentCoreControlClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new BedrockAgentCoreMemoryDescriptions(builder.build());
    }

    @Override
    public Optional<MemoryResource> describe(String memoryId) {
        try {
            // GetMemory nests everything under memory(). Reading name and memoryArn from the
            // top level instead would print "Unknown" and a blank ARN against a perfectly
            // healthy deployment.
            var memory = client.getMemory(request -> request.memoryId(memoryId)).memory();
            // The status as a string rather than the enum: one this SDK version does not know
            // about should be reported as the service named it, not as UNKNOWN_TO_SDK_VERSION.
            return Optional.of(new MemoryResource(orDefault(memory.name(), UNKNOWN_NAME), orDefault(memory.arn(), ""),
                    orDefault(memory.statusAsString(), UNKNOWN_STATUS)));
        }
        catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
        catch (BedrockAgentCoreControlException ex) {
            throw new ResourceLookupException(describe(ex), ex);
        }
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * @param ex the exception the control plane raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and an NPE here would abort
     * the run rather than reporting the check as failed
     */
    private static String describe(BedrockAgentCoreControlException ex) {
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
