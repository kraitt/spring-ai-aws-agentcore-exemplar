package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import java.util.Optional;

/**
 * Describes the deployed AgentCore Memory resource, so the validator need not know about the
 * AgentCore control plane.
 *
 * <p>
 * A memory that does not exist is an empty result rather than an exception, as in
 * {@link GatewayDescriptions}: the validator reports it as an issue about that memory, which is
 * a different outcome from a call that could not be made at all.
 */
public interface MemoryDescriptions extends AutoCloseable {

    /**
     * @param memoryId the memory to describe
     * @return it, empty when no memory has that id
     * @throws ResourceLookupException when it cannot be described
     */
    Optional<MemoryResource> describe(String memoryId);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }

    /**
     * @param name the memory's own name, which the deployment chose
     * @param arn its ARN
     * @param status its status, {@code ACTIVE} on a healthy one
     */
    record MemoryResource(String name, String arn, String status) {
    }
}
