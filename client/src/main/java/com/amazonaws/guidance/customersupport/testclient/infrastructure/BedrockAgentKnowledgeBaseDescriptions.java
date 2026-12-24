package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;
import software.amazon.awssdk.services.bedrockagent.model.BedrockAgentException;
import software.amazon.awssdk.services.bedrockagent.model.ResourceNotFoundException;

import java.util.Optional;

/**
 * Describes Knowledge Bases through the Bedrock Agent control plane, using its
 * {@code bedrock-agent} API.
 */
public class BedrockAgentKnowledgeBaseDescriptions implements KnowledgeBaseDescriptions {

    /** What the check prints for a field the service left unset. */
    private static final String UNKNOWN_NAME = "Unknown";

    private static final String UNKNOWN_STATUS = "UNKNOWN";

    private final BedrockAgentClient client;

    public BedrockAgentKnowledgeBaseDescriptions(BedrockAgentClient client) {
        this.client = client;
    }

    /**
     * @param region the region the knowledge bases are deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    public static BedrockAgentKnowledgeBaseDescriptions forRegion(String region, String profile) {
        var builder = BedrockAgentClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new BedrockAgentKnowledgeBaseDescriptions(builder.build());
    }

    @Override
    public Optional<KnowledgeBase> describe(String knowledgeBaseId) {
        try {
            var knowledgeBase = client
                .getKnowledgeBase(request -> request.knowledgeBaseId(knowledgeBaseId))
                .knowledgeBase();
            // The status as a string rather than the enum: one this SDK version does not know
            // about should be reported as the service named it, not as UNKNOWN_TO_SDK_VERSION.
            return Optional.of(new KnowledgeBase(orDefault(knowledgeBase.name(), UNKNOWN_NAME),
                    orDefault(knowledgeBase.statusAsString(), UNKNOWN_STATUS)));
        }
        catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
        catch (BedrockAgentException ex) {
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
     * the run rather than reporting the one knowledge base as unchecked
     */
    private static String describe(BedrockAgentException ex) {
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
