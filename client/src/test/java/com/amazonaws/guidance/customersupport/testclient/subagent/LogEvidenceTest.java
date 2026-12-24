package com.amazonaws.guidance.customersupport.testclient.subagent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LogEvidenceTest {

    /** The order management script's leak patterns, the widest of the four. */
    private static final List<String> ORDER_PATTERNS = ExpectedSubAgent.ORDER_MANAGEMENT.sensitivePatterns();

    /** The invoke-or-call pair every script but the troubleshooting one looks for. */
    private static final List<String> ORDER_ACTIONS = ExpectedSubAgent.ORDER_MANAGEMENT.toolActionPatterns();

    private static LogEvidence evidenceIn(String... messages) {
        return LogEvidence.in(List.of(messages), ORDER_ACTIONS, ORDER_PATTERNS);
    }

    @Test
    void findsNothingInNoLogsAtAll() {
        var evidence = LogEvidence.in(List.of(), ORDER_ACTIONS, ORDER_PATTERNS);

        assertThat(evidence.logEventCount()).isZero();
        assertThat(evidence.jwtProcessed()).isFalse();
        assertThat(evidence.toolInvoked()).isFalse();
        assertThat(evidence.gatewayCalled()).isFalse();
        assertThat(evidence.sensitiveData()).isFalse();
        assertThat(evidence.usedItsTools()).isFalse();
    }

    @Test
    void readsAHealthyInvocationsLogs() {
        var evidence = evidenceIn("Validating Authorization header for customer cust001",
                "Invoked tool order_management_get_orders", "POST to gateway https://gw.example.com/mcp",
                "Returned 3 orders");

        assertThat(evidence.logEventCount()).isEqualTo(4);
        assertThat(evidence.jwtProcessed()).isTrue();
        assertThat(evidence.toolInvoked()).isTrue();
        assertThat(evidence.gatewayCalled()).isTrue();
        assertThat(evidence.sensitiveData()).isFalse();
        assertThat(evidence.usedItsTools()).isTrue();
    }

    @Test
    void matchesRegardlessOfCase() {
        assertThat(evidenceIn("CALLING TOOL GetOrders").toolInvoked()).isTrue();
    }

    @Test
    void needsBothAToolAndAnActionWordToCountAToolInvoked() {
        // "tool" on its own is not evidence of one being used, and neither is "invoke".
        assertThat(evidenceIn("Loaded 4 tool definitions").toolInvoked()).isFalse();
        assertThat(evidenceIn("Invoking model").toolInvoked()).isFalse();
        assertThat(evidenceIn("Tool call started").toolInvoked()).isTrue();
    }

    @Test
    void missesAToolLineWordedAsInvokingRatherThanInvoked() {
        // The pattern is the substring "invoke", which "invoking" does not contain -- so the
        // most natural way to log the thing being looked for goes unseen. A check that relies
        // on how a log line happens to be phrased is why the gateway half of the same test
        // exists.
        assertThat(evidenceIn("Invoking tool order_management_get_orders").toolInvoked()).isFalse();
        assertThat(evidenceIn("Invoked tool order_management_get_orders").toolInvoked()).isTrue();
    }

    @Test
    void countsTheAgentAsWorkingOnEitherKindOfEvidence() {
        assertThat(evidenceIn("tool invoke").usedItsTools()).isTrue();
        assertThat(evidenceIn("gateway responded").usedItsTools()).isTrue();
    }

    @Test
    void flagsATokenLoggedInFull() {
        assertThat(evidenceIn("Authorization: Bearer eyJhbGciOi...").sensitiveData()).isTrue();
    }

    @Test
    void flagsAPasswordOrASecret() {
        assertThat(evidenceIn("password=hunter2").sensitiveData()).isTrue();
        assertThat(evidenceIn("Loaded secret from Secrets Manager").sensitiveData()).isTrue();
    }

    @Test
    void doesNotFlagTheWordBearerWithoutATokenAfterIt() {
        // The pattern is "bearer " with a trailing space, so a header name on its own is fine.
        assertThat(evidenceIn("Authorization scheme: Bearer").sensitiveData()).isFalse();
    }

    @Test
    void treatsAnyMentionOfHttpAsAGatewayCall() {
        // Blunt: almost any request log line says http.
        assertThat(evidenceIn("Started HTTP request").gatewayCalled()).isTrue();
    }

    @Test
    void appliesWhicheverLeakPatternsTheCallerAsksFor() {
        var innocent = List.of("Cache miss for key order-42");

        // The order management script's list has a bare "key", so this trips it; the product
        // recommendation script's does not, so the same line is fine there. Pinned because it
        // is the difference between two checks passing and failing on identical logs.
        assertThat(LogEvidence.in(innocent, ORDER_ACTIONS, ORDER_PATTERNS).sensitiveData()).isTrue();
        assertThat(LogEvidence
            .in(innocent, ORDER_ACTIONS, ExpectedSubAgent.PRODUCT_RECOMMENDATION.sensitivePatterns())
            .sensitiveData()).isFalse();
    }

    @Test
    void findsNoLeakWhenAskedToLookForNothing() {
        // Which is what the personalization script does: it never looks.
        assertThat(LogEvidence.in(List.of("Authorization: Bearer eyJhbGciOi..."), ORDER_ACTIONS,
                ExpectedSubAgent.PERSONALIZATION.sensitivePatterns()).sensitiveData()).isFalse();
    }

    @Test
    void stillCatchesARealLeakWithTheNarrowerPatterns() {
        var patterns = ExpectedSubAgent.PRODUCT_RECOMMENDATION.sensitivePatterns();

        assertThat(LogEvidence.in(List.of("Authorization: Bearer eyJhbGciOi..."), ORDER_ACTIONS, patterns)
            .sensitiveData()).isTrue();
        assertThat(LogEvidence.in(List.of("password=hunter2"), ORDER_ACTIONS, patterns).sensitiveData()).isTrue();
        assertThat(LogEvidence.in(List.of("Loaded secret from Secrets Manager"), ORDER_ACTIONS, patterns)
            .sensitiveData()).isTrue();
    }

    @Test
    void appliesWhicheverToolActionPatternsTheCallerAsksFor() {
        var kbLine = List.of("Tool kb-query returned 3 passages");

        // The troubleshooting script's list has "kb-query", so this counts as a tool being
        // used there and does not for any of the others. Pinned because it is the difference
        // between two checks passing and failing on identical logs.
        assertThat(LogEvidence.in(kbLine, ExpectedSubAgent.TROUBLESHOOTING.toolActionPatterns(), ORDER_PATTERNS)
            .toolInvoked()).isTrue();
        assertThat(LogEvidence.in(kbLine, ORDER_ACTIONS, ORDER_PATTERNS).toolInvoked()).isFalse();
    }

    @Test
    void stillNeedsTheWordToolWithTheWiderActionPatterns() {
        // "kb-query" widens what counts as an action, not what counts as a tool: the message
        // still has to say "tool" as well, exactly as the troubleshooting script requires.
        assertThat(LogEvidence.in(List.of("kb-query returned 3 passages"),
                ExpectedSubAgent.TROUBLESHOOTING.toolActionPatterns(), ORDER_PATTERNS).toolInvoked()).isFalse();
    }
}
