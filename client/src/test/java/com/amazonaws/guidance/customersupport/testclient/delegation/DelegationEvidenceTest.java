package com.amazonaws.guidance.customersupport.testclient.delegation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DelegationEvidenceTest {

    private static final String SESSION_ID = "test-delegation-order-abc-session";

    /** The order agent's runtime, named as the configuration and the supervisor's logs name it. */
    private static final String ORDER_RUNTIME = "cust_support_OrderManagementAgent-146ul9HIcw";

    /** What a Strands supervisor logs when it hands an order query to the order agent. */
    private static final String DELEGATION_LINE = "{\"tool_calls\": [{\"name\": \"order_management_tool\"}]}";

    /**
     * What this repository's Java supervisor logs at the moment it hands the work over --
     * {@code SubAgentToolSupport.invokeRuntime}'s "Calling runtime {} at {}".
     */
    private static final String JAVA_DELEGATION_LINE = "c.a.g.c.s.tools.SubAgentToolSupport : Calling runtime "
            + ORDER_RUNTIME + " at https://bedrock-agentcore.eu-west-1.amazonaws.com/runtimes/arn%3Aaws%3A...";

    private static DelegationEvidence evidenceIn(String... messages) {
        return DelegationEvidence.in(List.of(messages), "order", ORDER_RUNTIME, SESSION_ID);
    }

    @Test
    void findsNothingInNoLogsAtAll() {
        var evidence = DelegationEvidence.in(List.of(), "order", ORDER_RUNTIME, SESSION_ID);

        assertThat(evidence.totalEvents()).isZero();
        assertThat(evidence.toolCallFound()).isFalse();
        assertThat(evidence.targetToolCalled()).isFalse();
        assertThat(evidence.customerIdFound()).isFalse();
        assertThat(evidence.sessionIdFound()).isFalse();
        assertThat(evidence.targetRuntimeMentioned()).isFalse();
    }

    @Test
    void readsADelegationTheScriptWouldPass() {
        var evidence = evidenceIn("Received request {\"customer_id\": \"cust001\", \"prompt\": \"...\"}",
                "Session " + SESSION_ID, DELEGATION_LINE, "Returned 3 orders");

        assertThat(evidence.totalEvents()).isEqualTo(4);
        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
        assertThat(evidence.customerIdFound()).isTrue();
        assertThat(evidence.sessionIdFound()).isTrue();
        assertThat(evidence.targetRuntimeMentioned()).isTrue();
    }

    @Test
    void acceptsEitherShapeOfToolCallLog() {
        assertThat(evidenceIn("emitting tool_calls").toolCallFound()).isTrue();
        assertThat(evidenceIn("content block of type tool_use").toolCallFound()).isTrue();
    }

    @Test
    void matchesToolUseRegardlessOfCaseButNotToolCalls() {
        // The helper lower-cases the message for "tool_use" and not for "tool_calls", so the
        // two behave differently on a shouted log line. Pinned because it looks like an
        // oversight rather than a decision, and reproducing it is the point.
        assertThat(evidenceIn("EMITTING TOOL_USE").toolCallFound()).isTrue();
        assertThat(evidenceIn("EMITTING TOOL_CALLS").toolCallFound()).isFalse();
    }

    @Test
    void countsOnlyTheToolNamesBuiltFromTheTargetName() {
        assertThat(evidenceIn("tool_use order_tool").targetToolCalled()).isTrue();
        assertThat(evidenceIn("tool_use order_management_tool").targetToolCalled()).isTrue();
        assertThat(evidenceIn("tool_use order_agent_tool").targetToolCalled()).isTrue();
        assertThat(evidenceIn("tool_use personalization_tool").targetToolCalled()).isFalse();
    }

    @Test
    void doesNotCountTheTargetToolNamedOutsideAToolCall() {
        // The helper only asks which tool was called of messages that already looked like a
        // call, so a line merely mentioning the tool is not evidence of one.
        var evidence = evidenceIn("Registered order_management_tool at startup");

        assertThat(evidence.toolCallFound()).isFalse();
        assertThat(evidence.targetToolCalled()).isFalse();
        assertThat(evidence.targetRuntimeMentioned()).isTrue();
    }

    @Test
    void readsWhatTheJavaSupervisorActuallyLogs() {
        // The Java supervisor logs no tool_calls and no tool_use: it announces the handover
        // as "Calling runtime <runtime id> at <endpoint>", naming the sub-agent's runtime
        // rather than a tool. That line is the delegation, so it is what the check reads.
        var evidence = evidenceIn("c.a.g.c.s.tools.OrderManagementTool : query = show my order history",
                JAVA_DELEGATION_LINE);

        assertThat(evidence.targetRuntimeMentioned()).isTrue();
        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
    }

    @Test
    void doesNotCountTheStartupLineAsADelegation() {
        // SubAgentTool's *constructor* logs "<agent> tool invoking runtimes in region ...",
        // so on a cold start all four tools log it before any request arrives. Counting it
        // would pass every delegation check at once whenever the container restarted inside
        // the log window -- the one false positive this check must not have.
        var evidence = evidenceIn("c.a.g.c.s.tools.OrderManagementTool      : order management tool "
                + "invoking runtimes in region eu-west-1");

        assertThat(evidence.targetRuntimeMentioned()).isTrue();
        assertThat(evidence.toolCallFound()).isFalse();
        assertThat(evidence.targetToolCalled()).isFalse();
    }

    @Test
    void doesNotCountAHandoverToAnotherAgentsRuntime() {
        // A delegation happened, but not the one this check is about.
        var evidence = evidenceIn("Calling runtime cust_support_PersonalizationAgent-e6SBqvC95O at https://x");

        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isFalse();
    }

    @Test
    void readsTheHandoverLineWhateverCaseItIsLoggedIn() {
        assertThat(evidenceIn("CALLING RUNTIME " + ORDER_RUNTIME.toUpperCase()).targetToolCalled()).isTrue();
    }

    @Test
    void stillReadsTheStrandsShapeItWasPortedFrom() {
        // Widening the patterns did not narrow them: a Strands supervisor's logs still read
        // as a delegation, so the check covers either implementation behind the same flag.
        var evidence = evidenceIn(DELEGATION_LINE);

        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
    }

    @Test
    void buildsItsToolNamesFromWhicheverTargetTheCallerNames() {
        var line = List.of("{\"tool_calls\": [{\"name\": \"personalization_tool\"}]}");

        // The same log line is a delegation for one check and not for the other, which is what
        // makes the two flags worth having separately.
        assertThat(DelegationEvidence.in(line, "personalization", "personalization-abc", SESSION_ID)
            .targetToolCalled()).isTrue();
        assertThat(DelegationEvidence.in(line, "order", ORDER_RUNTIME, SESSION_ID).targetToolCalled()).isFalse();
    }

    @Test
    void readsWhatTheJavaSupervisorLogsForPersonalizationToo() {
        var runtime = "cust_support_PersonalizationAgent-e6SBqvC95O";
        var evidence = DelegationEvidence.in(List.of("Calling runtime " + runtime + " at https://x"),
                "personalization", runtime, SESSION_ID);

        assertThat(evidence.targetRuntimeMentioned()).isTrue();
        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
    }

    @Test
    void fallsBackToTheToolNamesWhenNoSubAgentRuntimeIsKnown() {
        // The runtime name comes from the harvested configuration, which a check running
        // against a partial one may not have. The Strands patterns still apply; what is lost
        // is only the ability to recognise the Java supervisor's handover.
        var evidence = DelegationEvidence.in(List.of(JAVA_DELEGATION_LINE, DELEGATION_LINE), "order", "", SESSION_ID);

        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
    }

    @Test
    void findsTheCustomerByFieldNameOrByTheFixtureIdTheHelperStillCarries() {
        assertThat(evidenceIn("customer_id = cust001").customerIdFound()).isTrue();
        // A customer id no configuration in this repository uses, left in the helper.
        assertThat(evidenceIn("resolved test-customer-001").customerIdFound()).isTrue();
        assertThat(evidenceIn("resolved cust001").customerIdFound()).isFalse();
    }

    @Test
    void findsTheSessionOnlyWhenItIsThisInvocationsOwn() {
        assertThat(evidenceIn("Session ID " + SESSION_ID).sessionIdFound()).isTrue();
        assertThat(evidenceIn("Session ID test-delegation-order-other-session").sessionIdFound()).isFalse();
    }

    @Test
    void matchesTheSessionIdCaseSensitively() {
        // As the helper does: it is compared against the message as it was logged.
        assertThat(evidenceIn("Session ID " + SESSION_ID.toUpperCase()).sessionIdFound()).isFalse();
    }

    @Test
    void ignoresAHandoverLoggedBeforeThisInvocationStarted() {
        // The window opens before the invocation -- a minute before it for the order check --
        // so an earlier run's handover can still be sitting in it. SupervisorAgent logs
        // "Session ID <id>" as the first thing it does with a request, so that line is where
        // this invocation begins and everything above it belongs to someone else's turn.
        var evidence = evidenceIn(JAVA_DELEGATION_LINE, "Session ID " + SESSION_ID,
                "Retrieved 0 messages for conversation");

        assertThat(evidence.sessionIdFound()).isTrue();
        assertThat(evidence.toolCallFound()).isFalse();
        assertThat(evidence.targetToolCalled()).isFalse();
    }

    @Test
    void readsAHandoverLoggedAfterThisInvocationStarted() {
        var evidence = evidenceIn("Session ID " + SESSION_ID, JAVA_DELEGATION_LINE);

        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
    }

    @Test
    void countsTheWholeWindowWhenThisInvocationIsNowhereInIt() {
        // CloudWatch may not have the opening line yet. Scoping to a session that is not there
        // would read as "it did not delegate", which is the failure this check exists to
        // report -- so with nothing to scope to, everything counts and sessionIdFound says why.
        var evidence = evidenceIn(JAVA_DELEGATION_LINE);

        assertThat(evidence.sessionIdFound()).isFalse();
        assertThat(evidence.toolCallFound()).isTrue();
        assertThat(evidence.targetToolCalled()).isTrue();
    }
}
