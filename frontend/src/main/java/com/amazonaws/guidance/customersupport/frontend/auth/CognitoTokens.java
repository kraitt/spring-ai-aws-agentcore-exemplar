package com.amazonaws.guidance.customersupport.frontend.auth;

import java.time.Duration;
import java.time.Instant;

/**
 * What the user pool issued for a signed-in customer.
 *
 * <p>
 * Held in the HTTP session and never serialised into a response. The access token is the
 * credential the AgentCore runtime's JWT authorizer expects; the refresh token is what lets a
 * long conversation outlive it.
 *
 * @param accessToken the token presented to the runtime as a bearer credential
 * @param refreshToken the token used to obtain a new access token. The pool issues it once, at
 * sign-in, and does not reissue it on refresh
 * @param expiresAt when the access token stops being accepted
 */
public record CognitoTokens(String accessToken, String refreshToken, Instant expiresAt) {

    /**
     * @param margin how much notice is wanted
     * @return whether the access token has expired, or will within {@code margin}
     * <p>
     * Used to refresh before invoking rather than after being rejected. A token that expires
     * mid-invocation cannot be recovered from: by then the response has been committed and the
     * only way left to report anything is an error frame in the stream.
     */
    public boolean expiresWithin(Duration margin) {
        return !Instant.now().plus(margin).isBefore(expiresAt);
    }

    /**
     * @param accessToken the freshly issued access token
     * @param expiresAt when it stops being accepted
     * @return these tokens with the access token replaced, carrying the refresh token forward
     */
    public CognitoTokens refreshedTo(String accessToken, Instant expiresAt) {
        return new CognitoTokens(accessToken, refreshToken, expiresAt);
    }

}
