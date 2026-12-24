package com.amazonaws.guidance.customersupport.testclient.propagation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ContextEvidenceTest {

    private static final String SESSION_ID = "test-delegation-order-abc";

    private static final String CUSTOMER_ID = "cust001";

    /**
     * The line every sub-agent logs first, and the one that marks where this invocation's
     * messages begin. The sub-agent appends its own suffix to the session it was handed, which
     * is why the check looks for the id inside the line rather than for the line itself.
     */
    private static final String STARTING = "OrderManagementAgent starting for customer cust001 in session "
            + SESSION_ID + "-session-order";

    /** The line that says the gateway accepted the token this invocation carried. */
    private static final String HANDSHAKE = "Discovered 4 gateway tools: [orders___get_orders]";

    private static ContextEvidence evidenceIn(String... messages) {
        return ContextEvidence.in(List.of(messages), SESSION_ID, CUSTOMER_ID);
    }

    @Test
    void findsNothingInNoLogsAtAll() {
        var evidence = ContextEvidence.in(List.of(), SESSION_ID, CUSTOMER_ID);

        assertThat(evidence.totalEvents()).isZero();
        assertThat(evidence.jwtReceived()).isFalse();
        assertThat(evidence.customerIdFound()).isFalse();
        assertThat(evidence.sessionIdFound()).isFalse();
        assertThat(evidence.invocationFound()).isFalse();
    }

    @Test
    void readsAHandOffThatCarriedEverything() {
        var evidence = evidenceIn(STARTING, HANDSHAKE);

        assertThat(evidence.totalEvents()).isEqualTo(2);
        assertThat(evidence.jwtReceived()).isTrue();
        assertThat(evidence.customerIdFound()).isTrue();
        assertThat(evidence.sessionIdFound()).isTrue();
        // The three the check rules on, and not the fourth: neither line these agents log says
        // "request", "invocation", "invoked" or "processing". Against a deployed runtime it
        // reads true anyway, off a failing metrics exporter's stack traces rather than off
        // anything the agent said. It is reported and never required, so it is left as it is
        // rather than widened here on the way past.
        assertThat(evidence.invocationFound()).isFalse();
    }

    @Test
    void countsTheGatewayHandshakeThisInvocationCompleted() {
        // The happy path logs nothing about the token: the agent opens the gateway with it,
        // and the gateway answering is the only evidence there is that it arrived intact.
        assertThat(evidenceIn(STARTING, HANDSHAKE).jwtReceived()).isTrue();
    }

    @Test
    void countsTheGatewayHandshakeWhicheverAgentLoggedIt() {
        // Product recommendation names the gateway in the line, having more than one; the
        // others do not. Both say the same thing about the token.
        assertThat(evidenceIn(STARTING, "Discovered 2 ORDERS gateway tools: [orders___get_orders]").jwtReceived())
            .isTrue();
    }

    @Test
    void matchesTheGatewayHandshakeRegardlessOfCase() {
        assertThat(evidenceIn(STARTING, "DISCOVERED 4 GATEWAY TOOLS: []").jwtReceived()).isTrue();
    }

    @Test
    void doesNotTakeMentioningAuthenticationForAuthentication() {
        // What this used to accept, and the reason it could not pass: in these runtimes every
        // line that mentions a token is a failure or a fallback, so a mention was evidence of
        // the opposite of what it was counted as.
        assertThat(evidenceIn(STARTING, "decoded the JWT", "caller authenticated").jwtReceived()).isFalse();
    }

    @Test
    void findsNoAuthenticationWhenTheHeaderNeverArrived() {
        assertThat(evidenceIn(STARTING, "Request carried no Authorization header; the gateway cannot be reached")
            .jwtReceived()).isFalse();
    }

    @Test
    void findsNoAuthenticationWhenTheAgentFellBackToTheTokenInThePayload() {
        // The header was stripped in flight. Personalization and troubleshooting still answer,
        // from the token in the payload, and so still reach the gateway -- but the hop this
        // check exists to verify did not carry the caller's credential.
        assertThat(evidenceIn(STARTING, "No Authorization header on the request; falling back to the jwt_token "
                + "in the payload", HANDSHAKE).jwtReceived()).isFalse();
    }

    @Test
    void doesNotCountAnEarlierInvocationsHandshake() {
        // The window holds whatever the runtime logged before this request, a previous run of
        // this same check included. A gateway opened with somebody else's token says nothing
        // about this hand-off.
        assertThat(evidenceIn(HANDSHAKE, STARTING).jwtReceived()).isFalse();
    }

    @Test
    void findsNoAuthenticationWhenTheSessionNeverReachedTheSubAgent() {
        // Nothing in the window can be attributed to an invocation that left no trace of
        // itself, however much of it looks like success.
        assertThat(evidenceIn(HANDSHAKE).jwtReceived()).isFalse();
    }

    @Test
    void doesNotCountAHandshakeLineThatCarriesTheTokenItself() {
        // A line proving authentication by printing the credential is not proof of anything
        // worth having.
        assertThat(evidenceIn(STARTING, "Discovered 4 gateway tools with eyJhbGciOiJIUzI1NiJ9.abc").jwtReceived())
            .isFalse();
    }

    @Test
    void looksForTheRawTokenMarkerCaseSensitively() {
        // "eyJ" is base64 and its case is what makes it a token; it is compared against the
        // message as it was logged rather than the lower-cased copy.
        assertThat(evidenceIn(STARTING, "Discovered 4 gateway tools with EYJHBGCIOI").jwtReceived()).isTrue();
        assertThat(evidenceIn(STARTING, "Discovered 4 gateway tools with eyJhbGciOi").jwtReceived()).isFalse();
    }

    @Test
    void findsTheCustomerByTheIdTheSupervisorWasInvokedAs() {
        // The line the sub-agents actually log. It names the customer and nothing else does,
        // so this is the whole of the evidence that the identity survived the hop.
        assertThat(evidenceIn("OrderManagementAgent starting for customer cust001 in session " + SESSION_ID)
            .customerIdFound()).isTrue();
        assertThat(evidenceIn("resolved cust001").customerIdFound()).isTrue();
    }

    @Test
    void doesNotTakeTheFieldNameOrAnotherCustomerForTheCustomer() {
        // A payload key proves the schema, not that this caller's identity travelled; and
        // cust002's request is somebody else's.
        assertThat(evidenceIn("reading customer_id from the payload").customerIdFound()).isFalse();
        assertThat(evidenceIn("starting for customer cust002").customerIdFound()).isFalse();
    }

    @Test
    void matchesTheCustomerRegardlessOfCase() {
        assertThat(evidenceIn("STARTING FOR CUSTOMER CUST001").customerIdFound()).isTrue();
    }

    @Test
    void findsNoCustomerWhenTheConfigurationNamesNone() {
        // Nothing to look for is not the same as having looked and found it.
        assertThat(ContextEvidence.in(List.of("starting for customer cust001"), SESSION_ID, "").customerIdFound())
            .isFalse();
        assertThat(ContextEvidence.in(List.of("starting for customer cust001"), SESSION_ID, null).customerIdFound())
            .isFalse();
    }

    @Test
    void findsTheSessionOnlyWhenItIsTheOneTheSupervisorWasInvokedUnder() {
        // The whole point: a session id that matches is one that travelled the hop.
        assertThat(evidenceIn("Session ID " + SESSION_ID).sessionIdFound()).isTrue();
        assertThat(evidenceIn("Session ID test-delegation-order-other").sessionIdFound()).isFalse();
    }

    @Test
    void countsAnyOfTheFourWordsForAnInvocation() {
        assertThat(evidenceIn("invoked").invocationFound()).isTrue();
        assertThat(evidenceIn("invocation started").invocationFound()).isTrue();
        assertThat(evidenceIn("processing").invocationFound()).isTrue();
        // Blunt, and the helper's own: almost any request log line says "request".
        assertThat(evidenceIn("Received request").invocationFound()).isTrue();
        assertThat(evidenceIn("shutting down").invocationFound()).isFalse();
    }
}
