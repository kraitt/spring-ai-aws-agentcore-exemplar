package com.amazonaws.guidance.customersupport.frontend.config;

/**
 * Raised when the deployment outputs cannot be read, or do not carry a value the application
 * needs.
 *
 * <p>
 * Thrown while the context is building rather than on the first request. A missing runtime ARN
 * makes every conversation fail identically, so failing at startup -- naming the file and the
 * absent key -- turns a confusing runtime error into an obvious one.
 */
public class ConfigurationException extends RuntimeException {

    public ConfigurationException(String message) {
        super(message);
    }

    public ConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }

}
