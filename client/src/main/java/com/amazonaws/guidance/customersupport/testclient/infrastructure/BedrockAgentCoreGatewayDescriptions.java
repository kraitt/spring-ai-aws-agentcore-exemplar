package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.BedrockAgentCoreControlException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ResourceNotFoundException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.TargetSummary;

import java.util.List;
import java.util.Optional;

/**
 * Describes Gateways through the AgentCore control plane, using its
 * {@code bedrock-agentcore-control} API.
 */
public class BedrockAgentCoreGatewayDescriptions implements GatewayDescriptions {

    private final BedrockAgentCoreControlClient client;

    public BedrockAgentCoreGatewayDescriptions(BedrockAgentCoreControlClient client) {
        this.client = client;
    }

    /**
     * @param region the region the gateways are deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    public static BedrockAgentCoreGatewayDescriptions forRegion(String region, String profile) {
        var builder = BedrockAgentCoreControlClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new BedrockAgentCoreGatewayDescriptions(builder.build());
    }

    @Override
    public Optional<String> describeStatus(String gatewayId) {
        try {
            // The string rather than the enum: a status this SDK version does not know about
            // should be reported as the service named it, not as UNKNOWN_TO_SDK_VERSION.
            return Optional.of(client.getGateway(request -> request.gatewayIdentifier(gatewayId)).statusAsString());
        }
        catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
        catch (BedrockAgentCoreControlException ex) {
            throw new ResourceLookupException(describe(ex), ex);
        }
    }

    @Override
    public Optional<List<String>> listTargetNames(String gatewayId) {
        try {
            // Paginated rather than reading the first page only: a gateway with more targets
            // than fit one page would otherwise look as though it were missing the ones that
            // spilled over.
            return Optional.of(client.listGatewayTargetsPaginator(request -> request.gatewayIdentifier(gatewayId))
                .stream()
                .flatMap(page -> page.items().stream())
                .map(TargetSummary::name)
                .toList());
        }
        catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
        catch (BedrockAgentCoreControlException ex) {
            throw new ResourceLookupException(describe(ex), ex);
        }
    }

    /**
     * @param ex the exception the control plane raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and an NPE here would abort
     * the run rather than reporting the one gateway as unchecked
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
