package com.amazonaws.guidance.customersupport.frontend.memory;

import java.util.List;

/**
 * What AgentCore Memory holds for one customer, in both halves, as the browser is told it.
 *
 * <p>
 * The actor and session are carried through rather than left implicit: they are the two keys
 * every namespace below is built from, and showing them is a large part of what the panel is
 * for.
 *
 * @param actorId the customer the records are filed under, which is the pool's
 * {@code custom:customer_id}
 * @param sessionId the conversation the events belong to
 * @param longTerm one group per strategy the memory resource declares, in the order it declares
 * them. A group with no records is a strategy that has extracted nothing yet, which is a
 * different thing from a strategy that is not there
 * @param shortTerm this conversation's turns, oldest first
 */
public record MemoryView(String actorId, String sessionId, List<StrategyRecords> longTerm,
        List<ConversationEvent> shortTerm) {
}
