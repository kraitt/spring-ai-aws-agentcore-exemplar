package com.amazonaws.guidance.customersupport.frontend.chat;

import java.util.UUID;

/**
 * Issues the AgentCore runtime session ids that give a conversation its continuity.
 *
 * <p>
 * Every turn of a conversation is invoked under the same id, which is what lets AgentCore
 * Memory relate them. Starting a new conversation means issuing a new one.
 */
public final class ConversationId {

    /**
     * The runtime's floor. An id shorter than this is rejected with HTTP 400 -- a failure that
     * is easy to misread as a problem with the prompt or the token, since nothing in the
     * response mentions the session id.
     */
    static final int MINIMUM_LENGTH = 33;

    private ConversationId() {
    }

    /**
     * @return a fresh session id
     * <p>
     * Two UUIDs rather than one. A single UUID is 36 characters and would pass, but only just;
     * concatenating two puts the result far enough clear of the floor that no future change to
     * the format can quietly cross it.
     */
    public static String generate() {
        return UUID.randomUUID() + "-" + UUID.randomUUID();
    }

}
