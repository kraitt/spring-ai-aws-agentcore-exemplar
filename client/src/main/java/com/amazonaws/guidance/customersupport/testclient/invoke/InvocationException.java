package com.amazonaws.guidance.customersupport.testclient.invoke;

/** Raised when a runtime invocation cannot be completed. */
public class InvocationException extends RuntimeException {

    public InvocationException(String message) {
        super(message);
    }

    public InvocationException(String message, Throwable cause) {
        super(message, cause);
    }
}
