package com.amazonaws.guidance.customersupport.testclient.auth;

/** Raised when a test user cannot be signed in. */
public class AuthenticationException extends RuntimeException {

    public AuthenticationException(String message) {
        super(message);
    }

    public AuthenticationException(String message, Throwable cause) {
        super(message, cause);
    }
}
