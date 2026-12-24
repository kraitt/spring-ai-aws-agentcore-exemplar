package com.amazonaws.guidance.customersupport.testclient.supervisor;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

/**
 * Prints what the supervisor's basic check finds as it goes.
 *
 * <p>
 * The thin rule and tick marks are this check's own; the banner and verdict around them are
 * {@link CheckReporter}'s. This class decides nothing about pass or fail -- it renders what it
 * is handed.
 */
@Component
public class SupervisorBasicReporter {

    private static final String THIN_RULE = "-".repeat(60);

    private final CheckReporter reporter;

    public SupervisorBasicReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    public void testStarting() {
        reporter.line("");
        reporter.line("Test: Supervisor Simple Query");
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

    public void statusAccepted(int status) {
        reporter.line("✓ Status: HTTP " + status);
    }

    public void responseValid() {
        reporter.line("✓ Response is valid");
    }

    public void testPassed() {
        reporter.line("✓ PASSED");
    }

    /** @param issue why the test failed, already worded as the check will report it */
    public void testFailed(String issue) {
        reporter.line("✗ FAILED: " + issue);
    }
}
