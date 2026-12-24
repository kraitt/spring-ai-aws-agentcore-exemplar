package com.amazonaws.guidance.customersupport.testclient.subagent;

import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * What a runtime's log messages say about the invocation that just ran.
 *
 * <p>
 * The patterns are substring matches over the lower-cased message and are blunt:
 * {@link #gatewayCalled()} accepts a mention of {@code http}, which almost any request log line
 * has, and the order management leak patterns include a bare {@code key}, which any message
 * mentioning "keys", a JSON {@code "key":} field or an idempotency key trips. They are kept as
 * they are because they are what decides pass or fail; a tighter set is a deliberate change to
 * what the check means and belongs in its own commit. Which tool-action and leak patterns
 * apply is the caller's to say, since the checks disagree -- see
 * {@link ExpectedSubAgent#toolActionPatterns()} and
 * {@link ExpectedSubAgent#sensitivePatterns()}.
 *
 * @param logEventCount how many messages were read
 * @param jwtProcessed whether the runtime logged anything about authenticating the caller.
 * Reported but not decisive: it is printed and never asserted
 * @param toolInvoked whether the runtime logged calling a tool
 * @param gatewayCalled whether the runtime logged reaching its Gateway
 * @param sensitiveData whether anything that should never be logged appears to have been
 */
public record LogEvidence(int logEventCount, boolean jwtProcessed, boolean toolInvoked, boolean gatewayCalled,
        boolean sensitiveData) {

    private static final List<String> JWT_PATTERNS = List.of("jwt", "authorization", "bearer");

    private static final List<String> GATEWAY_PATTERNS = List.of("gateway", "http");

    /**
     * @param messages what the runtime logged
     * @param toolActionPatterns what a message has to say alongside "tool" for this agent's
     * script to count a tool as used
     * @param sensitivePatterns what this agent's script treats as a leak, empty when it does
     * not look -- which reads as nothing having leaked, since nothing was looked for
     * @return what those messages amount to
     */
    public static LogEvidence in(List<String> messages, List<String> toolActionPatterns,
            List<String> sensitivePatterns) {
        var lowered = messages.stream().map(message -> message.toLowerCase(Locale.ROOT)).toList();
        return new LogEvidence(messages.size(), anyContainsAny(lowered, JWT_PATTERNS),
                anyMatches(lowered, message -> message.contains("tool") && containsAny(message, toolActionPatterns)),
                anyContainsAny(lowered, GATEWAY_PATTERNS), anyContainsAny(lowered, sensitivePatterns));
    }

    /**
     * @return whether the logs show the agent doing its job -- reaching a tool or its Gateway.
     * Either will do: the two are logged inconsistently depending on which layer emitted the
     * line
     */
    public boolean usedItsTools() {
        return toolInvoked || gatewayCalled;
    }

    private static boolean anyContainsAny(List<String> messages, List<String> patterns) {
        return anyMatches(messages, message -> containsAny(message, patterns));
    }

    private static boolean anyMatches(List<String> messages, Predicate<String> predicate) {
        return messages.stream().anyMatch(predicate);
    }

    private static boolean containsAny(String message, List<String> patterns) {
        return patterns.stream().anyMatch(message::contains);
    }
}
