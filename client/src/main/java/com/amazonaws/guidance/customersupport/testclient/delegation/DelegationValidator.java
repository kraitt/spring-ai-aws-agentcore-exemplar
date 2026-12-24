package com.amazonaws.guidance.customersupport.testclient.delegation;

import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Runs the test each {@code --verify-delegation-*} check defines: that asking the supervisor
 * something only one sub-agent can answer makes it hand the work to that sub-agent.
 *
 * <p>
 * Unlike the sub-agent checks this asks nothing of the answer -- the supervisor's reply is
 * expected to be an ordinary one, and what is being checked is who produced it, which only the
 * supervisor's own logs record.
 */
@Component
public class DelegationValidator {

    /**
     * How many log events to read. The helper's own budget was 200, and that is a count rather
     * than a duration: on the supervisor runtime, measured at ~310 events a minute with 86% of
     * them {@code OtlpMeterRegistry} stack traces, 200 events buys about forty seconds.
     * <p>
     * The handover is logged first in the turn and the sub-agent's answer takes some thirty
     * seconds more, after which this waits another fifteen for CloudWatch -- so the line this
     * check exists to find was routinely the one evicted, failing a supervisor that had
     * delegated correctly. Sized for several minutes of that noise instead. The window is
     * bounded by its start time regardless, so a quiet runtime is not read any further back.
     */
    private static final int LOG_EVENT_LIMIT = 2000;

    /** The log group AgentCore writes a runtime's default endpoint to. */
    private static final String LOG_GROUP_FORMAT = "/aws/bedrock-agentcore/runtimes/%s-DEFAULT";

    /**
     * The shortest session id AgentCore accepts: {@code Value at 'runtimeSessionId' failed to
     * satisfy constraint: Member must have length greater than or equal to 33}.
     * <p>
     * These scripts clear it on their own, unlike the sub-agent ones -- their names are long
     * enough that the epoch second carries them past 33 (40 characters for the order script, 42
     * for the personalization one). The UUID here replaces the epoch second for a different
     * reason: two runs started within the same second would otherwise share a session, and a
     * session is a conversation the supervisor remembers.
     */
    private static final int MINIMUM_SESSION_ID_LENGTH = 33;

    private final RuntimeInvoker invoker;

    private final DelegationReporter reporter;

    public DelegationValidator(RuntimeInvoker invoker, DelegationReporter reporter) {
        this.invoker = invoker;
        this.reporter = reporter;
    }

    /**
     * @param delegation which delegation is being checked
     * @param target where and as whom to invoke the supervisor
     * @param subAgentRuntimeName the expected sub-agent's runtime name, which the supervisor's
     * handover line names. Blank when the configuration does not carry it
     * @param logs the reader to look for evidence through
     * @param logPropagationPause how long to wait for CloudWatch to catch up before reading
     * @return the issues found, empty when the test passed
     */
    public List<String> validate(ExpectedDelegation delegation, InvocationTarget target, String subAgentRuntimeName,
            RuntimeLogs logs, Duration logPropagationPause) {
        reporter.testStarting(delegation.label());

        // The window opens before the invocation rather than at it, as the script's
        // "1 minute buffer to catch all logs" does. It costs nothing here: what is looked for
        // is specific enough that an earlier run's lines cannot be mistaken for this one's --
        // except, of course, for a delegation that an earlier run provoked.
        var since = Instant.now().minus(delegation.logWindowBuffer());
        var sessionId = sessionId(delegation.sessionPrefix(), delegation.sessionSuffix());

        var invocation = invoker.invoke(target.runtimeArn(), target.region(), target.token(), target.customerId(),
                sessionId, RuntimeInvoker.Payload.PROMPT, delegation.query());
        reporter.invoking(invocation.endpoint(), delegation.query());
        reporter.responded(invocation.status());
        if (invocation.status() >= 400 && invocation.hasBody()) {
            reporter.errorBody(invocation.body());
        }
        if (!invocation.succeeded()) {
            return failed("Supervisor invocation failed (HTTP %d)".formatted(invocation.status()));
        }
        reporter.invocationSucceeded(invocation.status());

        reporter.waitingForLogs(logPropagationPause);
        pause(logPropagationPause);

        var logGroup = LOG_GROUP_FORMAT.formatted(InvocationTarget.runtimeNameIn(target.runtimeArn()));
        reporter.queryingLogs(logGroup, delegation.targetRuntimeName());
        DelegationEvidence evidence;
        try {
            evidence = DelegationEvidence.in(logs.messagesSince(logGroup, since, LOG_EVENT_LIMIT),
                    delegation.targetRuntimeName(), subAgentRuntimeName, sessionId);
        }
        catch (ResourceLookupException ex) {
            // The helper prints the failure and returns (False, {}), which the script reports
            // as a failure to query rather than as a failure to delegate. The distinction is
            // worth keeping: one is a broken check, the other a broken supervisor.
            reporter.logsUnreadable(ex.getMessage());
            return failed("Failed to query delegation logs");
        }
        if (evidence.totalEvents() == 0) {
            // Also (False, {}) in the helper, and so also reported as a failure to query --
            // the script has no separate message for a supervisor that logged nothing.
            reporter.noLogEvents();
            return failed("Failed to query delegation logs");
        }

        reporter.evidenceFound(evidence);
        if (!evidence.toolCallFound()) {
            return failed("No tool call to sub-agent found in logs");
        }
        if (!evidence.targetToolCalled()) {
            return failed("Target tool not called in logs");
        }
        reporter.testPassed(delegation.label());
        return List.of();
    }

    private List<String> failed(String issue) {
        reporter.testFailed(issue);
        return List.of(issue);
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * @param name what to name the session after
     * @param suffix what this check puts after the unique part, empty when it puts nothing
     * @return a session id at least {@value #MINIMUM_SESSION_ID_LENGTH} characters long, which
     * the UUID is what carries it past
     */
    static String sessionId(String name, String suffix) {
        return "test-%s-%s%s".formatted(name, UUID.randomUUID(), suffix);
    }
}
