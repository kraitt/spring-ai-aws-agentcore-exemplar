package com.amazonaws.guidance.customersupport.frontend.memory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers turning the namespace templates the memory resource declares into the namespaces
 * {@code ListMemoryRecords} is actually called with.
 *
 * <p>
 * The templates are the CDK stack's to define -- {@code /facts/{actorId}} and the rest -- and
 * are read back off the resource rather than copied here, for the same reason the supervisor
 * discovers its strategies instead of declaring them.
 */
class MemoryNamespaceTest {

    private static final String ACTOR = "CUST001";

    private static final String SESSION = "session-1";

    @Test
    void fillsInTheActorTheRecordsAreFiledUnder() {
        assertThat(MemoryNamespace.resolve("/facts/{actorId}", ACTOR, SESSION)).contains("/facts/CUST001");
    }

    @Test
    void fillsInBothWhenTheNamespaceIsScopedToOneSession() {
        assertThat(MemoryNamespace.resolve("/summaries/{actorId}/{sessionId}", ACTOR, SESSION))
                .contains("/summaries/CUST001/session-1");
    }

    @Test
    void leavesANamespaceWithNoPlaceholdersAlone() {
        assertThat(MemoryNamespace.resolve("/facts", ACTOR, SESSION)).contains("/facts");
    }

    /**
     * The reason this returns an optional at all. AgentCore allows placeholders beyond the two
     * substituted here, and a namespace still carrying one would be sent to the service as a
     * literal, match no records, and reach the panel as an empty section -- indistinguishable
     * from a strategy that has genuinely extracted nothing. Skipping it is the honest outcome.
     */
    @Test
    void refusesANamespaceItCannotFullyResolve() {
        assertThat(MemoryNamespace.resolve("/custom/{memoryStrategyId}", ACTOR, SESSION)).isEmpty();
    }

}
