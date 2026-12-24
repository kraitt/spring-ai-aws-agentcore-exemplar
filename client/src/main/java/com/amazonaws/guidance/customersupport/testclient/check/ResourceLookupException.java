package com.amazonaws.guidance.customersupport.testclient.check;

/**
 * Raised when a deployed resource cannot be described, absence aside: a check reports a
 * resource that is not there as an issue about that resource, and one it could not ask about
 * as an issue about the asking.
 */
public class ResourceLookupException extends RuntimeException {

    public ResourceLookupException(String message) {
        super(message);
    }

    public ResourceLookupException(String message, Throwable cause) {
        super(message, cause);
    }
}
