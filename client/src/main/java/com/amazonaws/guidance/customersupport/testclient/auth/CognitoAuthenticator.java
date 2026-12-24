package com.amazonaws.guidance.customersupport.testclient.auth;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthRequest;

import java.util.Map;

/** Signs test users in against the customer support user pool. */
public class CognitoAuthenticator implements AutoCloseable {

    private final CognitoIdentityProviderClient client;

    public CognitoAuthenticator(CognitoIdentityProviderClient client) {
        this.client = client;
    }

    /**
     * Builds an authenticator against the profile and region the configuration names.
     * @param config the loaded test configuration
     * @return an authenticator the caller must close
     */
    public static CognitoAuthenticator forConfig(TestUsersConfig config) {
        return forRegion(config.region(), config.profile());
    }

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return an authenticator the caller must close
     */
    public static CognitoAuthenticator forRegion(String region, String profile) {
        var builder = CognitoIdentityProviderClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CognitoAuthenticator(builder.build());
    }

    /**
     * @param clientId the user pool app client to authenticate against
     * @param username the test user's email
     * @param password the test user's password
     * @return the access token, which is what the runtime's JWT authorizer expects
     * @throws AuthenticationException when the pool rejects the login or answers with a
     * challenge instead of a token
     */
    public String authenticate(String clientId, String username, String password) {
        try {
            var response = client.initiateAuth(InitiateAuthRequest.builder()
                    .clientId(clientId)
                    .authFlow(AuthFlowType.USER_PASSWORD_AUTH)
                    .authParameters(Map.of("USERNAME", username, "PASSWORD", password))
                    .build());

            var result = response.authenticationResult();
            if (result == null || result.accessToken() == null) {
                throw new AuthenticationException("Authentication for %s returned no token (challenge: %s)"
                        .formatted(username, response.challengeNameAsString()));
            }
            return result.accessToken();
        }
        catch (CognitoIdentityProviderException ex) {
            // The password is deliberately left out: this message is printed and logged.
            throw new AuthenticationException("Authentication failed for %s: %s".formatted(username, describe(ex)), ex);
        }
    }

    /**
     * @param ex the exception the pool raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and letting that NPE escape
     * would abort the whole run instead of failing the one scenario
     */
    private static String describe(CognitoIdentityProviderException ex) {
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
