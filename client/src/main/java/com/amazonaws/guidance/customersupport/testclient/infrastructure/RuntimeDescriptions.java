package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import java.util.Optional;

/**
 * Describes a deployed AgentCore Runtime, so the validator need not know about the AgentCore
 * control plane.
 *
 * <p>
 * A runtime that does not exist is an empty result rather than an exception, as in
 * {@link GatewayDescriptions}: the validator reports it as an issue alongside everything else
 * it found, which is a different outcome from a call that could not be made at all.
 */
public interface RuntimeDescriptions extends AutoCloseable {

    /**
     * @param runtimeId the runtime to describe, its id rather than its ARN
     * @return its status, empty when no runtime has that id
     * @throws ResourceLookupException when the runtime cannot be described
     */
    Optional<String> describeStatus(String runtimeId);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }
}
