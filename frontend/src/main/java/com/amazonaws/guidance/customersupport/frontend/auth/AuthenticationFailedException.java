package com.amazonaws.guidance.customersupport.frontend.auth;

/**
 * Raised when the user pool will not issue tokens: bad credentials, an unusable challenge, or a
 * refresh token the pool no longer honours.
 *
 * <p>
 * The message carries only what the pool itself said. The password is never included -- this
 * message reaches a log, and a credential that has been logged has to be treated as disclosed.
 */
public class AuthenticationFailedException extends RuntimeException {

    public AuthenticationFailedException(String message) {
        super(message);
    }

    public AuthenticationFailedException(String message, Throwable cause) {
        super(message, cause);
    }

}
