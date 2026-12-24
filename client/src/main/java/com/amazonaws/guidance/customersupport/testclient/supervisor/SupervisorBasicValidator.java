package com.amazonaws.guidance.customersupport.testclient.supervisor;

import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Runs the test {@code --verify-supervisor-basic} defines: that the supervisor answers an
 * ordinary question with something shaped like an answer.
 *
 * <p>
 * The shallowest of the supervisor checks, and the only one that reads what came back rather
 * than what was logged -- so it is also the only one that neither waits for CloudWatch nor
 * needs permission to read it. It says nothing about whether the supervisor delegated, or even
 * whether its answer was any good; only that something came back in a shape that carries an
 * answer. What that shape is, is {@link ResponseValidity}.
 */
@Component
public class SupervisorBasicValidator {

    /** What the script asks, which any healthy supervisor can answer. */
    static final String QUERY = "What is the status of my recent orders?";

    /** What the script names its session after. */
    private static final String SESSION_NAME = "supervisor-basic";

    private final RuntimeInvoker invoker;

    private final SupervisorBasicReporter reporter;

    private final ObjectMapper mapper;

    public SupervisorBasicValidator(RuntimeInvoker invoker, SupervisorBasicReporter reporter, ObjectMapper mapper) {
        this.invoker = invoker;
        this.reporter = reporter;
        this.mapper = mapper;
    }

    /**
     * @param target where and as whom to invoke the supervisor
     * @return the issues found, empty when the test passed
     */
    public List<String> validate(InvocationTarget target) {
        reporter.testStarting();

        var invocation = invoker.invoke(target.runtimeArn(), target.region(), target.token(), target.customerId(),
                sessionId(), RuntimeInvoker.Payload.PROMPT, QUERY);
        reporter.invoking(invocation.endpoint(), QUERY);
        reporter.responded(invocation.status());
        if (invocation.status() >= 400 && invocation.hasBody()) {
            reporter.errorBody(invocation.body());
        }
        if (!invocation.succeeded()) {
            // The script asserts success and then asserts the status is 200, which is the same
            // thing twice: its helper calls anything but 200 a failure. One message covers it.
            return failed("Runtime invocation failed (HTTP %d)".formatted(invocation.status()));
        }
        reporter.statusAccepted(invocation.status());

        var validity = ResponseValidity.of(invocation.body(), mapper);
        if (!validity.valid()) {
            // The script reports the first issue only, whatever else the helper collected.
            return failed("Invalid response: " + validity.firstIssue());
        }
        reporter.responseValid();
        reporter.testPassed();
        return List.of();
    }

    private List<String> failed(String issue) {
        reporter.testFailed(issue);
        return List.of(issue);
    }

    /**
     * @return a session id named as the script names its own, with a UUID where it puts the
     * epoch second so two runs in the same second cannot share a conversation
     */
    static String sessionId() {
        return "test-%s-%s-session".formatted(SESSION_NAME, UUID.randomUUID());
    }
}
