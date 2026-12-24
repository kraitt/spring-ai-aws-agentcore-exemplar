package com.amazonaws.guidance.customersupport.testclient.setup;

/** Raised when a stack cannot be queried or the collected configuration cannot be written. */
public class SetupException extends RuntimeException {

    public SetupException(String message) {
        super(message);
    }

    public SetupException(String message, Throwable cause) {
        super(message, cause);
    }
}
