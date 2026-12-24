package com.amazonaws.guidance.customersupport.frontend.memory;

import java.util.Optional;

/**
 * Turns a namespace template the memory resource declares into the namespace records are
 * actually stored under.
 *
 * <p>
 * The templates belong to the CDK stack -- it is what names {@code /facts/{actorId}},
 * {@code /preferences/{actorId}} and {@code /summaries/{actorId}/{sessionId}} -- so they are
 * read back off the resource rather than copied into this application. A strategy added to the
 * stack then appears in the panel with no change here.
 */
final class MemoryNamespace {

    private static final String ACTOR_PLACEHOLDER = "{actorId}";

    private static final String SESSION_PLACEHOLDER = "{sessionId}";

    /** What a placeholder this class does not know how to fill starts with. */
    private static final String UNRESOLVED = "{";

    private MemoryNamespace() {
    }

    /**
     * @param template the namespace as the memory resource declares it
     * @param actorId the customer whose records are wanted
     * @param sessionId the conversation whose records are wanted, for the templates scoped to
     * one
     * @return the namespace to query, empty when the template carries a placeholder this does
     * not know how to fill
     * <p>
     * Empty rather than the half-substituted string. AgentCore allows placeholders beyond
     * these two, and querying one as a literal would match no records and reach the panel as an
     * empty section -- which reads as "the assistant remembers nothing about you" rather than
     * as the omission it is.
     */
    static Optional<String> resolve(String template, String actorId, String sessionId) {
        var namespace = template.replace(ACTOR_PLACEHOLDER, actorId).replace(SESSION_PLACEHOLDER, sessionId);
        return namespace.contains(UNRESOLVED) ? Optional.empty() : Optional.of(namespace);
    }

}
