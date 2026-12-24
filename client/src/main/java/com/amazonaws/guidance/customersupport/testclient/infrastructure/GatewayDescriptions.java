package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import java.util.List;
import java.util.Optional;

/**
 * Describes a deployed Gateway, so the validator need not know about the AgentCore control
 * plane.
 *
 * <p>
 * A gateway that does not exist is an empty result rather than an exception, as in
 * {@link CognitoDescriptions}: the validator reports it as an issue alongside everything else
 * it found, which is a different outcome from a call that could not be made at all.
 */
public interface GatewayDescriptions extends AutoCloseable {

    /**
     * @param gatewayId the gateway to describe
     * @return its status, empty when no gateway has that id
     * @throws ResourceLookupException when the gateway cannot be described
     */
    Optional<String> describeStatus(String gatewayId);

    /**
     * @param gatewayId the gateway whose targets to list
     * @return the names of its targets, in the order the service returns them and empty when
     * no gateway has that id -- as opposed to a gateway that exists and carries none, which is
     * a present but empty list
     * @throws ResourceLookupException when the targets cannot be listed
     */
    Optional<List<String>> listTargetNames(String gatewayId);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }
}
