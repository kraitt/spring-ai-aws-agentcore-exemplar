package com.amazonaws.guidance.customersupport.testclient.config;

/** Raised when a configuration file the harness needs is absent or unreadable. */
public class ConfigNotFoundException extends RuntimeException {

    public ConfigNotFoundException(String message) {
        super(message);
    }

    public ConfigNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
