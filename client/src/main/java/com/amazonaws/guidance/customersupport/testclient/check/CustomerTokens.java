package com.amazonaws.guidance.customersupport.testclient.check;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.auth.CognitoAuthenticator;
import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;

/**
 * Signs the test customer in, so the runner does not build a Cognito client itself and can be
 * exercised without credentials.
 */
@FunctionalInterface
public interface CustomerTokens {

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @param clientId the user pool app client to authenticate against
     * @param user the customer to sign in as
     * @return their access token, which is what the runtime's JWT authorizer expects
     * @throws AuthenticationException when the pool rejects the login
     */
    String signIn(String region, String profile, String clientId, TestUsersConfig.TestUser user);

    /** @return tokens from the deployed user pool */
    static CustomerTokens fromCognito() {
        return (region, profile, clientId, user) -> {
            try (var authenticator = CognitoAuthenticator.forRegion(region, profile)) {
                return authenticator.authenticate(clientId, user.email(), user.password());
            }
        };
    }
}
