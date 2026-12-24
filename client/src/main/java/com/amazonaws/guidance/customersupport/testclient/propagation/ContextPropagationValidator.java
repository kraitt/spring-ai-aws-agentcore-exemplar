package com.amazonaws.guidance.customersupport.testclient.propagation;

import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.delegation.ExpectedDelegation;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Runs what {@code check_subagent_logs} exists to check: that asking the supervisor something
 * makes the caller's context arrive at the sub-agent it hands the work to.
 *
 * <p>
 * The delegation checks stop at the supervisor -- they read its logs and see that it called a
 * tool. This carries on one hop: it reads the <em>sub-agent's</em> logs and asks what turned
 * up there. A supervisor that delegates while dropping the customer's identity passes those
 * checks and fails this one, and the difference matters, because the sub-agents resolve who is
 * calling from the token they are handed rather than from anything in the query.
 */
@Component
public class ContextPropagationValidator {

    /**
     * How many log events to read.
     * <p>
     * A hundred, where {@code check_delegation_in_logs} reads two hundred. Nothing in either
     * helper explains the difference; it is reproduced rather than settled, as their other
     * disagreements are.
     */
    private static final int LOG_EVENT_LIMIT = 100;

    /** The log group AgentCore writes a runtime's default endpoint to. */
    private static final String LOG_GROUP_FORMAT = "/aws/bedrock-agentcore/runtimes/%s-DEFAULT";

    private final RuntimeInvoker invoker;

    private final ContextPropagationReporter reporter;

    public ContextPropagationValidator(RuntimeInvoker invoker, ContextPropagationReporter reporter) {
        this.invoker = invoker;
        this.reporter = reporter;
    }

    /**
     * @param delegation which delegation to provoke, and so which sub-agent's logs to read
     * @param supervisor where and as whom to invoke the supervisor
     * @param subAgentRuntimeArn the sub-agent runtime whose logs carry the answer
     * @param logs the reader to look for evidence through
     * @param logPropagationPause how long to wait for CloudWatch to catch up before reading
     * @return the issues found, empty when the context arrived
     */
    public List<String> validate(ExpectedDelegation delegation, InvocationTarget supervisor,
            String subAgentRuntimeArn, RuntimeLogs logs, Duration logPropagationPause) {
        reporter.testStarting(delegation.label());

        var since = Instant.now().minus(delegation.logWindowBuffer());
        var sessionId = sessionId(delegation.sessionPrefix());
        reporter.session(sessionId);

        var invocation = invoker.invoke(supervisor.runtimeArn(), supervisor.region(), supervisor.token(),
                supervisor.customerId(), sessionId, RuntimeInvoker.Payload.PROMPT, delegation.query());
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

        var logGroup = LOG_GROUP_FORMAT.formatted(InvocationTarget.runtimeNameIn(subAgentRuntimeArn));
        reporter.queryingLogs(logGroup);
        ContextEvidence evidence;
        try {
            evidence = ContextEvidence.in(logs.messagesSince(logGroup, since, LOG_EVENT_LIMIT), sessionId,
                    supervisor.customerId());
        }
        catch (ResourceLookupException ex) {
            // The helper prints the failure and returns (False, {}), which reads as a failure
            // to query rather than a failure to propagate -- one is a broken check, the other
            // a broken hand-off.
            reporter.logsUnreadable(ex.getMessage());
            return failed("Failed to query sub-agent logs");
        }
        if (evidence.totalEvents() == 0) {
            // Also (False, {}) in the helper. Worth reading twice here: no events in the
            // sub-agent's window is consistent with the supervisor never having called it at
            // all, which is what --verify-delegation-* is for.
            reporter.noLogEvents();
            return failed("No log events found in sub-agent logs");
        }

        reporter.evidenceFound(evidence);

        // The helper collects four findings and rules on none of them, having no caller to
        // rule for. These are the three that say the context arrived; the fourth, that the
        // sub-agent logged handling a request at all, is implied by any of them and is
        // reported rather than required.
        var issues = new ArrayList<String>();
        if (!evidence.jwtReceived()) {
            issues.add("No evidence the sub-agent authenticated the caller");
        }
        if (!evidence.customerIdFound()) {
            issues.add("Customer id did not reach the sub-agent");
        }
        if (!evidence.sessionIdFound()) {
            issues.add("Session id did not reach the sub-agent");
        }
        if (!issues.isEmpty()) {
            issues.forEach(reporter::testFailed);
            return List.copyOf(issues);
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
     * @return a session id named as the delegation scripts name theirs, with a UUID where they
     * put the epoch second. This is the value the check then looks for in the sub-agent's logs,
     * so it has to be one nothing else could have produced
     */
    static String sessionId(String name) {
        return "test-%s-%s".formatted(name, UUID.randomUUID());
    }
}
