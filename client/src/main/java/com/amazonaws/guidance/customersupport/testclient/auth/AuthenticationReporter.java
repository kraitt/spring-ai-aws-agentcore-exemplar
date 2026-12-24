package com.amazonaws.guidance.customersupport.testclient.auth;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

/**
 * Prints what the authentication check finds as it goes.
 *
 * <p>
 * The banner and verdict around the tick-marked lines are {@link CheckReporter}'s. This class
 * decides nothing about pass or fail -- it renders what it is handed.
 */
@Component
public class AuthenticationReporter {

    private static final String THIN_RULE = "-".repeat(60);

    private final CheckReporter reporter;

    public AuthenticationReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    public void stepStarting(String name) {
        reporter.line("");
        reporter.line(name);
        reporter.line(THIN_RULE);
    }

    /** @param username the user that was created */
    public void userCreated(String username) {
        reporter.line("✓ Created test user: " + username);
    }

    /** @param username the user that was already there */
    public void userAlreadyExisted(String username) {
        reporter.line("✓ Test user already exists: " + username);
    }

    /**
     * Says the check left the pool as it found it, which is the default and worth stating
     * given the other branch does not.
     */
    public void userCreationSkipped() {
        reporter.line("  Skipping user creation (pass --create-test-user to create it)");
    }

    public void signingIn(String username, String userPoolId) {
        reporter.line("  Signing in as %s".formatted(username));
        reporter.line("  User pool: " + userPoolId);
        reporter.line("  Auth flow: ADMIN_NO_SRP_AUTH");
    }

    /** Printed only when the pool raised the first-login challenge and it was answered. */
    public void firstLoginChallengeAnswered() {
        reporter.line("✓ Answered NEW_PASSWORD_REQUIRED (the password is now permanent)");
    }

    /**
     * @param token the access token, of which only the length is printed -- the token itself is
     * a bearer credential and this output is what the checks print to a terminal and a log
     */
    public void tokenObtained(String token) {
        reporter.line("✓ Access token obtained (%d characters)".formatted(token.length()));
    }

    public void stepPassed() {
        reporter.line("✓ PASSED");
    }

    /** @param issue why the check failed, already worded as it will be reported */
    public void stepFailed(String issue) {
        reporter.line("✗ FAILED: " + issue);
    }
}
