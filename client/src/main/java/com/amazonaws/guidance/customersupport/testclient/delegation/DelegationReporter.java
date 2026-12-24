package com.amazonaws.guidance.customersupport.testclient.delegation;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Prints what a delegation check finds as it goes.
 *
 * <p>
 * The thin rule and indentation are this check's own; the banner and verdict around them are
 * {@link CheckReporter}'s. This class decides nothing about pass or fail -- it renders what it
 * is handed.
 */
@Component
public class DelegationReporter {

    private static final String THIN_RULE = "-".repeat(60);

    private final CheckReporter reporter;

    public DelegationReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    /** @param label the sub-agent the supervisor is expected to delegate to */
    public void testStarting(String label) {
        reporter.line("");
        reporter.line("Test: Supervisor Delegation to " + label);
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

    public void waitingForLogs(Duration pause) {
        reporter.line("Waiting for logs to propagate...");
        if (!pause.isZero()) {
            reporter.line("  (%d seconds)".formatted(pause.toSeconds()));
        }
    }

    /**
     * @param logGroup the supervisor's log group
     * @param targetRuntimeName the short name the tool names looked for are built from
     */
    public void queryingLogs(String logGroup, String targetRuntimeName) {
        reporter.line("");
        reporter.line("  Querying CloudWatch log group: " + logGroup);
        reporter.line("  Looking for delegation to: " + targetRuntimeName);
    }

    public void noLogEvents() {
        reporter.line("  No log events found");
    }

    /** @param message why the log query failed, as CloudWatch reported it */
    public void logsUnreadable(String message) {
        reporter.line("  Failed to query logs: " + message);
    }

    /** @param evidence what the logs amount to */
    public void evidenceFound(DelegationEvidence evidence) {
        reporter.line("  Found %d log events".formatted(evidence.totalEvents()));
        reporter.line("");
        reporter.line("  Delegation Analysis:");
        reporter.line("    Total log events: " + evidence.totalEvents());
        reporter.line("    Tool call found: " + evidence.toolCallFound());
        reporter.line("    Target tool called: " + evidence.targetToolCalled());
        reporter.line("    Customer ID found: " + evidence.customerIdFound());
        reporter.line("    Session ID found: " + evidence.sessionIdFound());
    }

    /** @param label the sub-agent the delegation reached */
    public void testPassed(String label) {
        reporter.line("");
        reporter.line("✓ Delegation to %s verified".formatted(label));
        reporter.line("✓ PASSED");
    }

    /** @param issue why the test failed, already worded as the check will report it */
    public void testFailed(String issue) {
        reporter.line("✗ FAILED: " + issue);
    }
}
