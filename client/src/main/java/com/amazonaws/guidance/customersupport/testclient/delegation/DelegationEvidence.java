package com.amazonaws.guidance.customersupport.testclient.delegation;

import java.util.List;
import java.util.Locale;

/**
 * What the supervisor's log messages say about the invocation that just ran, and whether they
 * show it handing the work to the sub-agent it was expected to.
 *
 * <p>
 * Two supervisor implementations log a delegation differently, and both are recognised:
 *
 * <ul>
 * <li>A Strands agent logs {@code tool_calls} or {@code tool_use}, naming the tool it called.
 * These are the patterns the check was ported from.</li>
 * <li>This repository's Java supervisor logs neither. It announces the handover in
 * {@code SubAgentToolSupport.invokeRuntime} as {@code Calling runtime <runtime id> at
 * <endpoint>}, naming the sub-agent's runtime rather than a tool -- its tools are
 * {@code findOrderDetails} and friends, which match none of the ported tool patterns.</li>
 * </ul>
 *
 * <p>
 * So {@link #toolCallFound()} accepts any of the three markers, and {@link #targetToolCalled()}
 * is set when such a message also names the expected target: one of the tool names built from
 * the short target name -- for "order" those are {@code order_tool},
 * {@code order_management_tool}, {@code order_agent_tool} and {@code order_recommendation_tool}
 * -- or the sub-agent's own runtime name out of the harvested configuration.
 *
 * <p>
 * What is deliberately <em>not</em> matched is {@code <agent> tool invoking runtimes in region
 * ...}. That line looks like a delegation and is not one: {@code SubAgentTool}'s constructor
 * logs it, so a cold start emits it for every sub-agent before any request arrives, and
 * counting it would pass every delegation check at once whenever the container restarted inside
 * the log window.
 *
 * <p>
 * {@link #customerIdFound()} accepts the literal {@code test-customer-001}, a customer id from
 * an earlier fixture set that no configuration in this repository still uses. It is reported
 * and never asserted, so it is left as it was.
 *
 * <p>
 * The case handling is inconsistent: {@code tool_calls}, {@code test-customer-001} and the
 * session id are matched against the message as it was logged, everything else against its
 * lower-cased form. So {@code TOOL_USE} counts and {@code TOOL_CALLS} does not. Left as it was
 * -- it decides nothing the Java supervisor's logs turn on, and changing it is a separate
 * question from whether this check can see a delegation at all.
 *
 * <p>
 * Both tool call findings are scoped to this invocation's own turn -- the messages from the one
 * naming its session id onwards. The window opens before the invocation, so without that an
 * earlier run's handover to the same sub-agent counts as this one's.
 *
 * @param totalEvents how many messages were read, which is the whole window rather than the
 * part of it this invocation logged
 * @param toolCallFound whether the supervisor logged calling any tool at all during this turn
 * @param targetToolCalled whether one of those tool calls was to the expected sub-agent's tool
 * @param customerIdFound whether the customer travelled with the request. Reported but not
 * decisive: it is printed and never asserted
 * @param sessionIdFound whether this invocation's session id appears. Reported, not decisive
 * @param targetRuntimeMentioned whether the target agent is named anywhere at all. Collected
 * but neither printed nor asserted
 */
public record DelegationEvidence(int totalEvents, boolean toolCallFound, boolean targetToolCalled,
        boolean customerIdFound, boolean sessionIdFound, boolean targetRuntimeMentioned) {

    /** The customer id the helper accepts besides the {@code customer_id} field name itself. */
    private static final String FIXTURE_CUSTOMER_ID = "test-customer-001";

    /**
     * How the Java supervisor announces a handover, lower-cased. Specific to the moment it
     * POSTs to the sub-agent, and so distinct from the "invoking runtimes" line its tools log
     * at construction.
     */
    private static final String HANDOVER_MARKER = "calling runtime ";

    /**
     * @param messages what the supervisor logged
     * @param targetRuntimeName the short name the expected sub-agent's tool names are built
     * from
     * @param subAgentRuntimeName the expected sub-agent's runtime name, as the configuration
     * records it and the supervisor's handover line names it. Blank when the configuration
     * does not carry it, which leaves only the tool names to match on
     * @param sessionId the session this invocation ran under
     * @return what those messages amount to
     */
    public static DelegationEvidence in(List<String> messages, String targetRuntimeName, String subAgentRuntimeName,
            String sessionId) {
        var toolPatterns = toolPatternsFor(targetRuntimeName.toLowerCase(Locale.ROOT));
        var loweredTarget = targetRuntimeName.toLowerCase(Locale.ROOT);
        var loweredRuntime = subAgentRuntimeName == null ? "" : subAgentRuntimeName.toLowerCase(Locale.ROOT);

        var turnBegins = turnBeginsAt(messages, sessionId);

        var toolCallFound = false;
        var targetToolCalled = false;
        var customerIdFound = false;
        var sessionIdFound = false;
        var targetRuntimeMentioned = false;

        // Message by message rather than pattern by pattern: whether the target tool was
        // called is only asked of messages that already look like a tool call, so a line
        // naming the tool without logging a call to it does not count.
        for (var index = 0; index < messages.size(); index++) {
            var message = messages.get(index);
            var lowered = message.toLowerCase(Locale.ROOT);

            // A handover is only this invocation's when it was logged after this invocation
            // opened. The other three findings are read from the whole window, as they were:
            // they are reported rather than asserted, and narrowing them would only make the
            // report say less about a window the reader may want to see all of.
            if (index >= turnBegins && (message.contains("tool_calls") || lowered.contains("tool_use")
                    || lowered.contains(HANDOVER_MARKER))) {
                toolCallFound = true;
                // The runtime name is only evidence when the configuration supplied one; an
                // empty needle would otherwise be found in every message.
                if (toolPatterns.stream().anyMatch(lowered::contains)
                        || (!loweredRuntime.isBlank() && lowered.contains(loweredRuntime))) {
                    targetToolCalled = true;
                }
            }
            if (lowered.contains("customer_id") || message.contains(FIXTURE_CUSTOMER_ID)) {
                customerIdFound = true;
            }
            if (message.contains(sessionId)) {
                sessionIdFound = true;
            }
            if (lowered.contains(loweredTarget)) {
                targetRuntimeMentioned = true;
            }
        }
        return new DelegationEvidence(messages.size(), toolCallFound, targetToolCalled, customerIdFound, sessionIdFound,
                targetRuntimeMentioned);
    }

    /**
     * Finds where this invocation's own turn starts in the window.
     *
     * <p>
     * The window opens before the invocation -- a whole minute before it for the order check --
     * so an earlier run's handover can still be in it, and the sub-agent runtime names the
     * handover is matched on are the same from one run to the next. {@code SupervisorAgent}
     * logs the session id as the first thing it does with a request, so that line is the
     * boundary.
     *
     * @param messages what the supervisor logged, oldest first
     * @param sessionId the session this invocation ran under
     * @return the index of the first message naming this session, or 0 when none does. Falling
     * back to the whole window is deliberate: CloudWatch may not have that opening line yet,
     * and scoping to a session that is not there would read as "it did not delegate" -- the
     * finding this check exists to report, and so the one it must not invent
     */
    private static int turnBeginsAt(List<String> messages, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return 0;
        }
        for (var index = 0; index < messages.size(); index++) {
            if (messages.get(index).contains(sessionId)) {
                return index;
            }
        }
        return 0;
    }

    /**
     * @param target the lower-cased short name of the expected sub-agent
     * @return the tool names that count as a delegation to it. The helper spells out four
     * suffixes so that one short name covers agents whose tools are named differently --
     * "product" reaching {@code product_recommendation_tool}, "order" reaching
     * {@code order_management_tool}
     */
    private static List<String> toolPatternsFor(String target) {
        return List.of(target + "_tool", target + "_management_tool", target + "_agent_tool",
                target + "_recommendation_tool");
    }
}
