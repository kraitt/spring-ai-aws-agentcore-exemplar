package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import java.util.List;
import java.util.Optional;

/**
 * Describes the deployed user pool and app client, so the validator need not know about the
 * Cognito SDK.
 *
 * <p>
 * A resource that does not exist is an empty result rather than an exception: the validator
 * reports it as an issue alongside everything else it found, which is a different outcome from
 * a call that could not be made at all.
 */
public interface CognitoDescriptions extends AutoCloseable {

    /**
     * @param userPoolId the pool to describe
     * @return the pool, empty when no pool has that id
     * @throws ResourceLookupException when the pool cannot be described
     */
    Optional<UserPool> describeUserPool(String userPoolId);

    /**
     * @param userPoolId the pool the client belongs to
     * @param clientId the app client to describe
     * @return the client, empty when the pool has no client with that id
     * @throws ResourceLookupException when the client cannot be described
     */
    Optional<AppClient> describeAppClient(String userPoolId, String clientId);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }

    /** @param name the pool's display name */
    record UserPool(String name) {
    }

    /**
     * @param name the client's display name
     * @param authFlows the explicit auth flows it allows, empty when it declares none
     */
    record AppClient(String name, List<String> authFlows) {

        public AppClient {
            authFlows = authFlows == null ? List.of() : List.copyOf(authFlows);
        }
    }
}
