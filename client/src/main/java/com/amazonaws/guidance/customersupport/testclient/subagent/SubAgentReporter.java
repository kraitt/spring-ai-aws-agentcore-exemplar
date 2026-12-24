package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Prints what a sub-agent check finds as it goes.
 *
 * <p>
 * The thin rule and tick marks are this check's own; the banner and verdict around them are
 * {@link CheckReporter}'s. This class decides nothing about pass or fail -- it renders what it
 * is handed.
 */
@Component
public class SubAgentReporter {

    private static final String THIN_RULE = "-".repeat(60);

    private final CheckReporter reporter;

    public SubAgentReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param number which of the check's tests is starting
     * @param name what it is called
     */
    public void testStarting(int number, String name) {
        reporter.line("");
        reporter.line("Test %d: %s".formatted(number, name));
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
        reporter.line("✓ Status: HTTP " + status);
    }

    /** Printed only by the agents whose script measures the answer. */
    public void responseLength(int characters) {
        reporter.line("✓ Response length: %d characters".formatted(characters));
    }

    public void waitingForLogs(Duration pause) {
        reporter.line("Waiting for logs to propagate...");
        if (!pause.isZero()) {
            reporter.line("  (%d seconds)".formatted(pause.toSeconds()));
        }
    }

    public void queryingLogs(String logGroup) {
        reporter.line("Querying logs from: " + logGroup);
    }

    /**
     * @param evidence what the logs amount to
     * @param reportsSensitiveData whether this agent's script looks for leaked credentials at
     * all; the one that does not never prints the line either
     */
    public void evidenceFound(LogEvidence evidence, boolean reportsSensitiveData) {
        reporter.line("✓ Found %d log events".formatted(evidence.logEventCount()));
        // The tick tracks the answer, not the verdict: a false here is worth seeing whether or
        // not it fails the check.
        tick(evidence.jwtProcessed(), "JWT processing: " + evidence.jwtProcessed());
        tick(evidence.toolInvoked(), "Tool invocation: " + evidence.toolInvoked());
        tick(evidence.gatewayCalled(), "Gateway call: " + evidence.gatewayCalled());
        if (reportsSensitiveData) {
            tick(!evidence.sensitiveData(), "No sensitive data: " + !evidence.sensitiveData());
        }
    }

    public void testPassed() {
        reporter.line("✓ PASSED");
    }

    /** @param issue why the test failed, already worded as the check will report it */
    public void testFailed(String issue) {
        reporter.line("✗ FAILED: " + issue);
    }

    private void tick(boolean satisfied, String line) {
        reporter.line("%s %s".formatted(satisfied ? "✓" : "✗", line));
    }
}
