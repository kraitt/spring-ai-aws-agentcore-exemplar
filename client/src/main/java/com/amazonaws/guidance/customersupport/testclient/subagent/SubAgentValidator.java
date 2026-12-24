package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Runs the two tests each sub-agent check defines: that its runtime answers an authenticated
 * invocation, and that what it logged while doing so shows it reaching its tools without
 * leaking anything.
 *
 * <p>
 * Both tests run whatever the other does, so one broken thing does not hide the state of the
 * other. Within a test the first failure stops it, since nothing after it can be trusted.
 */
@Component
public class SubAgentValidator {

    /** How many log events to read. */
    private static final int LOG_EVENT_LIMIT = 200;

    /** The log group AgentCore writes a runtime's default endpoint to. */
    private static final String LOG_GROUP_FORMAT = "/aws/bedrock-agentcore/runtimes/%s-DEFAULT";

    /**
     * The shortest session id AgentCore accepts.
     * <p>
     * An obvious name such as {@code test-order-<epoch seconds>} is 21 characters, and the
     * service rejects it outright: {@code Value at 'runtimeSessionId' failed to satisfy
     * constraint: Member must have length greater than or equal to 33}. Every invocation would
     * then fail with HTTP 400 whatever the agent does. A UUID is what the scenario harness
     * uses, and it clears the bound with room to spare while keeping the name readable.
     */
    private static final int MINIMUM_SESSION_ID_LENGTH = 33;

    private final RuntimeInvoker invoker;

    private final SubAgentReporter reporter;

    public SubAgentValidator(RuntimeInvoker invoker, SubAgentReporter reporter) {
        this.invoker = invoker;
        this.reporter = reporter;
    }

    /**
     * @param subAgent which sub-agent is being checked
     * @param target where and as whom to invoke it
     * @param logs the reader to look for evidence through
     * @param logPropagationPause how long to wait for CloudWatch to catch up before reading
     * @return the issues found, empty when both tests passed
     */
    public List<String> validate(ExpectedSubAgent subAgent, InvocationTarget target, RuntimeLogs logs,
            Duration logPropagationPause) {
        var issues = new ArrayList<String>();
        invocationTest(subAgent, target).ifPresent(issues::add);
        toolUsageTest(subAgent, target, logs, logPropagationPause).ifPresent(issues::add);
        return issues;
    }

    /**
     * Test 1: the runtime answers an authenticated invocation.
     * @return the issue found, empty when it did
     */
    private Optional<String> invocationTest(ExpectedSubAgent subAgent, InvocationTarget target) {
        reporter.testStarting(1, subAgent.label() + " Runtime Invocation");

        var invocation = invoke(target, subAgent.invocationQuery(), sessionId(subAgent.sessionPrefix()));
        if (!invocation.succeeded()) {
            return failed("Runtime invocation failed (HTTP %d)".formatted(invocation.status()));
        }
        if (!invocation.hasBody()) {
            return failed("Response body is empty");
        }
        reporter.invocationSucceeded(invocation.status());

        if (subAgent.minimumResponseLength() > 0) {
            // Measured against the body as it came back, rather than against a parsed and
            // re-rendered copy of it.
            var length = invocation.body().length();
            reporter.responseLength(length);
            if (length <= subAgent.minimumResponseLength()) {
                return failed("Response too short");
            }
        }
        reporter.testPassed();
        return Optional.empty();
    }

    /**
     * Test 2: what the runtime logged while answering shows it reaching its tools, and shows
     * nothing it should not have logged.
     * @return the issue found, empty when it did
     */
    private Optional<String> toolUsageTest(ExpectedSubAgent subAgent, InvocationTarget target,
            RuntimeLogs logs, Duration logPropagationPause) {
        reporter.testStarting(2, subAgent.label() + " Gateway Tool Usage");

        var startedAt = Instant.now();
        var invocation = invoke(target, subAgent.toolQuery(), sessionId(subAgent.sessionPrefix() + "-tools"));
        if (!invocation.succeeded()) {
            return failed("Agent invocation failed (HTTP %d)".formatted(invocation.status()));
        }

        reporter.waitingForLogs(logPropagationPause);
        pause(logPropagationPause);

        var logGroup = LOG_GROUP_FORMAT.formatted(InvocationTarget.runtimeNameIn(target.runtimeArn()));
        reporter.queryingLogs(logGroup);
        LogEvidence evidence;
        try {
            evidence = LogEvidence.in(logs.messagesSince(logGroup, startedAt, LOG_EVENT_LIMIT),
                    subAgent.toolActionPatterns(), subAgent.sensitivePatterns());
        }
        catch (ResourceLookupException ex) {
            return failed(ex.getMessage());
        }
        if (evidence.logEventCount() == 0) {
            return failed("No log events found");
        }

        reporter.evidenceFound(evidence, subAgent.checksSensitiveData());
        if (!evidence.usedItsTools()) {
            return failed("No evidence of tool/gateway usage in logs");
        }
        if (subAgent.checksSensitiveData() && evidence.sensitiveData()) {
            return failed("Sensitive data found in logs");
        }
        reporter.testPassed();
        return Optional.empty();
    }

    private RuntimeInvoker.Invocation invoke(InvocationTarget target, String query, String sessionId) {
        var invocation = invoker.invoke(target.runtimeArn(), target.region(), target.token(), target.customerId(),
                sessionId, RuntimeInvoker.Payload.QUERY, query);
        reporter.invoking(invocation.endpoint(), query);
        reporter.responded(invocation.status());
        if (invocation.status() >= 400 && invocation.hasBody()) {
            reporter.errorBody(invocation.body());
        }
        return invocation;
    }

    private Optional<String> failed(String issue) {
        reporter.testFailed(issue);
        return Optional.of(issue);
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
     * @return a session id AgentCore will accept: the name and a UUID, which is what carries it
     * past {@value #MINIMUM_SESSION_ID_LENGTH} characters
     */
    static String sessionId(String name) {
        return "test-%s-%s".formatted(name, UUID.randomUUID());
    }

}
