package com.amazonaws.guidance.customersupport.testclient.propagation;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Prints what the context propagation check finds as it goes.
 *
 * <p>
 * The lines are {@code check_subagent_logs}' own prints; the banner and verdict around them are
 * {@link CheckReporter}'s. This class decides nothing about pass or fail -- it renders what it
 * is handed.
 */
@Component
public class ContextPropagationReporter {

    private static final String THIN_RULE = "-".repeat(60);

    private final CheckReporter reporter;

    public ContextPropagationReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    /** @param label the sub-agent whose logs will be read */
    public void testStarting(String label) {
        reporter.line("");
        reporter.line("Test: Context Propagation to " + label);
        reporter.line(THIN_RULE);
    }

    public void invoking(String endpoint, String query) {
        reporter.line("  Invoking Runtime endpoint: " + endpoint);
        reporter.line("  Prompt: " + query);
    }

    public void responded(int status) {
        reporter.line("  Response status: " + status);
    }

    /** @param body the error body, of which the first 500 characters are printed */
    public void errorBody(String body) {
        reporter.line("  Error response: " + body.substring(0, Math.min(body.length(), 500)));
    }

    public void invocationSucceeded(int status) {
        reporter.line("✓ Supervisor invoked successfully (HTTP %d)".formatted(status));
    }

    /** @param sessionId the session the supervisor was invoked under, which should travel */
    public void session(String sessionId) {
        reporter.line("  Session: " + sessionId);
    }

    public void waitingForLogs(Duration pause) {
        reporter.line("Waiting for logs to propagate...");
        if (!pause.isZero()) {
            reporter.line("  (%d seconds)".formatted(pause.toSeconds()));
        }
    }

    /** @param logGroup the sub-agent's log group, not the supervisor's */
    public void queryingLogs(String logGroup) {
        reporter.line("");
        reporter.line("  Querying sub-agent log group: " + logGroup);
    }

    public void noLogEvents() {
        reporter.line("  No log events found in sub-agent logs");
    }

    /** @param message why the log query failed, as CloudWatch reported it */
    public void logsUnreadable(String message) {
        reporter.line("  Failed to query sub-agent logs: " + message);
    }

    /** @param evidence what the sub-agent's logs amount to */
    public void evidenceFound(ContextEvidence evidence) {
        reporter.line("  Found %d log events in sub-agent logs".formatted(evidence.totalEvents()));
        reporter.line("");
        reporter.line("  Context Analysis:");
        reporter.line("    Total log events: " + evidence.totalEvents());
        reporter.line("    JWT received: " + evidence.jwtReceived());
        reporter.line("    Customer ID found: " + evidence.customerIdFound());
        reporter.line("    Session ID found: " + evidence.sessionIdFound());
        reporter.line("    Invocation found: " + evidence.invocationFound());
    }

    /** @param label the sub-agent the context reached */
    public void testPassed(String label) {
        reporter.line("");
        reporter.line("✓ Context reached the %s agent".formatted(label));
        reporter.line("✓ PASSED");
    }

    /** @param issue why the test failed, already worded as the check will report it */
    public void testFailed(String issue) {
        reporter.line("✗ FAILED: " + issue);
    }
}
