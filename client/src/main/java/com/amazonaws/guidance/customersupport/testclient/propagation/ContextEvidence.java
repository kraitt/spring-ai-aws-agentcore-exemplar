package com.amazonaws.guidance.customersupport.testclient.propagation;

import java.util.List;
import java.util.Locale;

/**
 * What a sub-agent's log messages say about the request that reached it, and whether the
 * caller's context travelled with it.
 *
 * <p>
 * This asks the other half of the delegation question: {@link
 * com.amazonaws.guidance.customersupport.testclient.delegation.DelegationEvidence} reads the
 * supervisor's logs to see that it handed the work on, and this reads the sub-agent's to see
 * what arrived -- the customer, the session, and an authenticated request rather than an
 * anonymous one.
 *
 * <p>
 * The patterns are the helper's own and are blunt in the same way its siblings are:
 * {@link #invocationFound()} accepts a mention of {@code request}, which almost any log line
 * has. {@link #customerIdFound()} is the exception, and deliberately so: the helper looked for
 * the field name {@code customer_id} or the literal {@code test-customer-001}, neither of which
 * the agents here log -- they name the customer, as in {@code starting for customer cust001}.
 * So this looks for the id the supervisor was actually invoked as, which is the only string
 * whose arrival says the identity survived the hop; a field name would only say the payload had
 * the shape it always has.
 *
 * <p>
 * {@link #jwtReceived()} is the one that had to be rebuilt rather than reproduced. The helper
 * looked for a message mentioning authorization, a JWT, a token or authentication, which the
 * agents here never log on the path where the token arrives: they open the gateway with it and
 * say nothing. Every line in these runtimes that mentions a token is a failure ({@code Request
 * carried no Authorization header}) or a fallback ({@code falling back to the jwt_token in the
 * payload}), so a mention was evidence of the opposite of what it was counted as, and the check
 * could not pass a healthy hand-off. What is logged instead, once the gateway has accepted the
 * caller's bearer token, is the tools it discovered -- a stronger claim than any mention, since
 * it says the token arrived, was well formed, and was honoured by something other than the agent
 * asserting so. So this looks for that handshake, and for the two lines that say it was reached
 * without the caller's credential.
 *
 * <p>
 * It is also the one finding read in order rather than over the whole window. The others ask
 * whether a string is anywhere in it, which is enough because only this invocation could have
 * produced them; a gateway handshake is not like that -- every earlier request in the window
 * logged one too, a previous run of this check included. So the handshake counts only from the
 * line naming this invocation's session onwards, and an invocation that left no such line has
 * nothing in the window that can be attributed to it.
 *
 * @param totalEvents how many messages were read
 * @param jwtReceived whether the sub-agent reached the gateway with the caller's token, without
 * logging the token itself
 * @param customerIdFound whether the customer travelled with the request
 * @param sessionIdFound whether the supervisor's session id travelled with it
 * @param invocationFound whether the sub-agent logged handling a request at all
 */
public record ContextEvidence(int totalEvents, boolean jwtReceived, boolean customerIdFound, boolean sessionIdFound,
        boolean invocationFound) {

    /**
     * What a sub-agent logs once the gateway has accepted the caller's token: the tools it
     * found there. Every agent logs it, and product recommendation names the gateway in the
     * middle of it -- {@code Discovered 2 ORDERS gateway tools} -- which is why the words
     * either side of the count are matched rather than the whole line.
     */
    private static final String GATEWAY_HANDSHAKE_PATTERN = "gateway tools";

    /**
     * What a sub-agent logs when the caller's credential did not reach it. One phrase covers
     * both ways of saying so: the request refused outright ({@code Request carried no
     * Authorization header}), and personalization and troubleshooting answering anyway
     * ({@code No Authorization header on the request; falling back to the jwt_token in the
     * payload}). The second still reaches the gateway, and so still logs a handshake, which is
     * why it has to be looked for rather than left to the handshake's absence: the header did
     * not survive the hop, whatever the payload made up for.
     */
    private static final List<String> MISSING_TOKEN_PATTERNS = List.of("no authorization header");

    /** What a raw JWT starts with: the base64 of {@code {"alg"} and so the sign of a leak. */
    private static final String RAW_TOKEN_MARKER = "eyJ";

    /** What a message about handling a request says, any one of them. */
    private static final List<String> INVOCATION_PATTERNS = List.of("invoked", "invocation", "request", "processing");

    /**
     * @param messages what the sub-agent logged
     * @param sessionId the session the supervisor invoked under, which should have travelled
     * @param customerId the customer the supervisor was invoked as, which should have travelled
     * with it. Blank or null when the configuration names none, which leaves nothing to look
     * for and so nothing found
     * @return what those messages amount to
     */
    public static ContextEvidence in(List<String> messages, String sessionId, String customerId) {
        // Lowered once, and only when there is one: the agents log the id as configured, but
        // matching on case would make the check turn on how a log line was phrased.
        var wantedCustomerId = customerId == null || customerId.isBlank() ? null
                : customerId.toLowerCase(Locale.ROOT);

        var customerIdFound = false;
        var sessionIdFound = false;
        var invocationFound = false;

        // Where this invocation's messages begin: the first line naming the session it was
        // invoked under. Everything before it belongs to some earlier request.
        var invocationStart = -1;

        for (var index = 0; index < messages.size(); index++) {
            var message = messages.get(index);
            var lowered = message.toLowerCase(Locale.ROOT);

            if (wantedCustomerId != null && lowered.contains(wantedCustomerId)) {
                customerIdFound = true;
            }
            if (message.contains(sessionId)) {
                sessionIdFound = true;
                if (invocationStart < 0) {
                    invocationStart = index;
                }
            }
            if (containsAny(lowered, INVOCATION_PATTERNS)) {
                invocationFound = true;
            }
        }
        return new ContextEvidence(messages.size(), authenticated(messages, invocationStart), customerIdFound,
                sessionIdFound, invocationFound);
    }

    /**
     * @param messages what the sub-agent logged
     * @param from where this invocation's messages begin, negative when its session never
     * appeared and so nothing in the window can be attributed to it
     * @return whether the sub-agent reached the gateway carrying the caller's token
     */
    private static boolean authenticated(List<String> messages, int from) {
        if (from < 0) {
            return false;
        }
        var reachedGateway = false;
        for (var message : messages.subList(from, messages.size())) {
            var lowered = message.toLowerCase(Locale.ROOT);

            if (containsAny(lowered, MISSING_TOKEN_PATTERNS)) {
                // Said of this invocation, so no handshake after it redeems the hop.
                return false;
            }
            // The leak is asked of the handshake itself: a line that proves the token arrived
            // by printing it proves nothing worth having.
            if (lowered.contains(GATEWAY_HANDSHAKE_PATTERN) && !message.contains(RAW_TOKEN_MARKER)) {
                reachedGateway = true;
            }
        }
        return reachedGateway;
    }

    private static boolean containsAny(String message, List<String> patterns) {
        return patterns.stream().anyMatch(message::contains);
    }
}
