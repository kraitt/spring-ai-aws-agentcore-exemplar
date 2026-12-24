package com.amazonaws.guidance.customersupport.testclient.auth;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminInitiateAuthRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminInitiateAuthResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminRespondToAuthChallengeRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ChallengeNameType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;

import java.util.Map;

/**
 * {@link CognitoAdministration} against a deployed user pool, through the {@code cognito-idp}
 * SDK client.
 */
public class CognitoAdministrator implements CognitoAdministration {

    private final CognitoIdentityProviderClient client;

    public CognitoAdministrator(CognitoIdentityProviderClient client) {
        this.client = client;
    }

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return an administrator the caller must close
     */
    public static CognitoAdministrator forRegion(String region, String profile) {
        var builder = CognitoIdentityProviderClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CognitoAdministrator(builder.build());
    }

    @Override
    public TestUser createTestUser(String userPoolId, String username, String temporaryPassword) {
        try {
            client.adminCreateUser(AdminCreateUserRequest.builder()
                .userPoolId(userPoolId)
                .username(username)
                .temporaryPassword(temporaryPassword)
                // So the pool does not email an invitation to an address that, for a test
                // user, is usually nobody's.
                .messageAction(MessageActionType.SUPPRESS)
                .build());
            return TestUser.CREATED;
        }
        catch (UsernameExistsException ex) {
            // Not a failure: reporting "already exists" and carrying on is what makes running
            // this twice harmless.
            return TestUser.ALREADY_EXISTED;
        }
        catch (CognitoIdentityProviderException ex) {
            throw new AuthenticationException("Failed to create test user %s: %s".formatted(username, describe(ex)),
                    ex);
        }
    }

    @Override
    public SignIn signIn(String userPoolId, String clientId, String username, String password) {
        try {
            var response = client.adminInitiateAuth(AdminInitiateAuthRequest.builder()
                .userPoolId(userPoolId)
                .clientId(clientId)
                .authFlow(AuthFlowType.ADMIN_NO_SRP_AUTH)
                .authParameters(Map.of("USERNAME", username, "PASSWORD", password))
                .build());

            var answeredChallenge = response.challengeName() == ChallengeNameType.NEW_PASSWORD_REQUIRED;
            if (answeredChallenge) {
                response = answerFirstLogin(userPoolId, clientId, username, password, response.session());
            }

            var result = response.authenticationResult();
            if (result == null || result.accessToken() == null) {
                // Covers any challenge this does not know how to answer -- MFA, for one.
                throw new AuthenticationException("Authentication did not return tokens for %s (challenge: %s)"
                    .formatted(username, response.challengeNameAsString()));
            }
            return new SignIn(result.accessToken(), answeredChallenge);
        }
        catch (CognitoIdentityProviderException ex) {
            // The password is deliberately left out: this message is printed and logged.
            throw new AuthenticationException("Authentication failed for %s: %s".formatted(username, describe(ex)), ex);
        }
    }

    /**
     * Answers {@code NEW_PASSWORD_REQUIRED} with the password already given, which is what
     * makes it permanent.
     * @return the pool's second answer, which carries the tokens when it accepted
     */
    private AdminInitiateAuthResponse answerFirstLogin(String userPoolId, String clientId, String username,
            String password, String session) {
        var answer = client.adminRespondToAuthChallenge(AdminRespondToAuthChallengeRequest.builder()
            .userPoolId(userPoolId)
            .clientId(clientId)
            .challengeName(ChallengeNameType.NEW_PASSWORD_REQUIRED)
            .challengeResponses(Map.of("USERNAME", username, "PASSWORD", password, "NEW_PASSWORD", password))
            .session(session)
            .build());

        // Rebuilt as an initiate-auth response so the caller has one shape to read whether or
        // not a challenge was answered along the way.
        return AdminInitiateAuthResponse.builder()
            .authenticationResult(answer.authenticationResult())
            .challengeName(answer.challengeName())
            .session(answer.session())
            .build();
    }

    /**
     * @param ex the exception the pool raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and letting that NPE escape
     * would abort the run instead of reporting the check as failed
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
