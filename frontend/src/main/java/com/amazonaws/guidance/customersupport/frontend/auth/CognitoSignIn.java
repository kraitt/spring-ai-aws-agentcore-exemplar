package com.amazonaws.guidance.customersupport.frontend.auth;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthResponse;

import java.time.Instant;
import java.util.Map;

/**
 * Exchanges a customer's credentials for tokens, and a refresh token for a fresh access token.
 *
 * <p>
 * The app client has no secret, so no {@code SECRET_HASH} is computed -- the same arrangement
 * the command line test client authenticates under.
 */
@Component
public class CognitoSignIn {

    private final CognitoIdentityProviderClient client;

    private final String userPoolClientId;

    /**
     * The only constructor, deliberately. A second one taking the client id directly would be
     * convenient for tests and would leave Spring with two candidates and no way to choose
     * between them -- which fails at startup, not at compile time, and not in any unit test.
     */
    public CognitoSignIn(CognitoIdentityProviderClient client, DeploymentOutputs outputs) {
        this.client = client;
        this.userPoolClientId = outputs.userPoolClientId();
    }

    /**
     * @param username the customer's email
     * @param password the customer's password
     * @return the tokens the pool issued
     * @throws AuthenticationFailedException when the pool rejects the credentials, or answers
     * with a challenge instead of tokens. A challenge is a failure here rather than a step to
     * follow: this application offers no way to answer one, so reporting it as a sign-in
     * failure naming the challenge is the most useful thing it can do
     */
    public CognitoTokens signIn(String username, String password) {
        var response = initiateAuth(AuthFlowType.USER_PASSWORD_AUTH,
                Map.of("USERNAME", username, "PASSWORD", password), "Sign-in");
        var result = authenticated(response, "Sign-in");
        return new CognitoTokens(result.accessToken(), result.refreshToken(), expiryOf(result));
    }

    /**
     * @param current the tokens whose access token has expired or is about to
     * @return the same tokens with a freshly issued access token
     * @throws AuthenticationFailedException when the pool will not honour the refresh token,
     * which is the point at which the customer has to sign in again
     * <p>
     * {@code REFRESH_TOKEN_AUTH} answers with an access token and no refresh token, so the
     * existing one is carried forward rather than read back off the response, where it is null.
     */
    public CognitoTokens refresh(CognitoTokens current) {
        var response = initiateAuth(AuthFlowType.REFRESH_TOKEN_AUTH,
                Map.of("REFRESH_TOKEN", current.refreshToken()), "Token refresh");
        var result = authenticated(response, "Token refresh");
        return current.refreshedTo(result.accessToken(), expiryOf(result));
    }

    private InitiateAuthResponse initiateAuth(AuthFlowType flow, Map<String, String> parameters, String attempt) {
        try {
            return client.initiateAuth(InitiateAuthRequest.builder()
                    .clientId(userPoolClientId)
                    .authFlow(flow)
                    .authParameters(parameters)
                    .build());
        }
        catch (CognitoIdentityProviderException ex) {
            // Only the pool's own message is carried through. The auth parameters -- which
            // include the password on the sign-in path -- are deliberately not mentioned.
            throw new AuthenticationFailedException("%s failed: %s".formatted(attempt, describe(ex)), ex);
        }
    }

    /**
     * @param response what the pool answered
     * @param attempt named in the failure, so a refresh failure is not mistaken for a bad password
     * @return the authentication result, guaranteed to carry an access token
     */
    private static AuthenticationResultType authenticated(InitiateAuthResponse response, String attempt) {
        var result = response.authenticationResult();
        if (result == null || result.accessToken() == null) {
            throw new AuthenticationFailedException(
                    "%s returned no token (challenge: %s)".formatted(attempt, response.challengeNameAsString()));
        }
        return result;
    }

    /**
     * @param result the authentication result, whose {@code expiresIn} is a duration in seconds
     * @return the instant the access token stops being accepted
     */
    private static Instant expiryOf(AuthenticationResultType result) {
        var expiresIn = result.expiresIn();
        // Defensive rather than expected: the pool always sets it, and treating an absent value
        // as already-expired forces a refresh instead of presenting a token that may be stale.
        return Instant.now().plusSeconds(expiresIn == null ? 0 : expiresIn);
    }

    /**
     * @param ex the exception the pool raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never reached the SDK's unmarshaller, and an NPE here would replace a
     * clear "wrong password" with a stack trace
     */
    private static String describe(CognitoIdentityProviderException ex) {
        var details = ex.awsErrorDetails();
        if (details != null && details.errorMessage() != null) {
            return details.errorMessage();
        }
        return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
    }

}
