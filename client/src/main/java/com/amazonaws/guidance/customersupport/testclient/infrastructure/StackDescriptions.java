package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import java.util.Optional;

/**
 * Describes a deployed CloudFormation stack, so the validator need not know about
 * CloudFormation.
 *
 * <p>
 * A stack that does not exist is an empty result rather than an exception, as in
 * {@link GatewayDescriptions}: the validator reports it as an issue alongside everything else
 * it found, which is a different outcome from a call that could not be made at all.
 */
public interface StackDescriptions extends AutoCloseable {

    /**
     * @param stackName the stack to describe
     * @return its status, empty when no stack has that name
     * @throws ResourceLookupException when the stack cannot be described
     */
    Optional<String> describeStatus(String stackName);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }
}
