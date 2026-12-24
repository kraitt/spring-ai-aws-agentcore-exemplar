package com.amazonaws.guidance.customersupport.frontend.memory;

/**
 * Raised when what AgentCore Memory holds cannot be read at all, as opposed to being read and
 * found to hold nothing.
 *
 * <p>
 * The distinction is the whole point. To whoever is watching, a panel showing nothing because
 * the memory is unreachable looks exactly like a panel showing nothing because the assistant
 * has learned nothing yet -- and the first is a broken demonstration presented as a working
 * one. The message is carried through to the browser so the panel can say which it is.
 */
public class MemoryUnavailableException extends RuntimeException {

    public MemoryUnavailableException(String message) {
        super(message);
    }

    public MemoryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

}
