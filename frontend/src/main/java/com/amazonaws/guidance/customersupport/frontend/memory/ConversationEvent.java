package com.amazonaws.guidance.customersupport.frontend.memory;

import java.time.Instant;

/**
 * One turn as AgentCore recorded it in the current conversation.
 *
 * <p>
 * This is the short term half: the raw events, not the assistant's account of them. A turn
 * appears here as soon as it is spoken, where a long term record only appears once a strategy
 * has extracted something from it.
 *
 * @param id the event's id
 * @param at when it was recorded
 * @param role who spoke, as the service names it
 * @param text what was said
 */
public record ConversationEvent(String id, Instant at, String role, String text) {
}
