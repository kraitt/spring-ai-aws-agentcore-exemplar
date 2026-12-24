package com.amazonaws.guidance.customersupport.testclient.check;

import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.util.List;

/**
 * Prints the frame every infrastructure check shares: the banner, the region, the verdict, and
 * the issue list.
 *
 * <p>
 * The layout is the {@code tests/integration/01_infrastructure} scripts', down to the
 * 60-column rules, so a check and the script it replaces can be compared while both exist.
 * They differ only in their wording and in the lines each prints as it goes, which is what
 * {@link #line(String)} and the per-check reporters are for. This class decides nothing about
 * pass or fail -- it renders what it is handed.
 */
@Component
public class CheckReporter {

    private static final String RULE = "=".repeat(60);

    private final PrintStream out;

    /**
     * Wired by Spring against standard output.
     * <p>
     * Spring picks this one because it is the only no-arg constructor and {@link PrintStream}
     * is not a bean; tests use the other and supply their own stream.
     */
    public CheckReporter() {
        this(System.out);
    }

    public CheckReporter(PrintStream out) {
        this.out = out;
    }

    /** @param title the check's banner, such as {@code Test: Gateways Validation} */
    public void runStarting(String title) {
        out.println(RULE);
        out.println(title);
        out.println(RULE);
        out.println();
    }

    /**
     * @param region the region being checked
     * @param subject what the check is about to do, such as {@code Checking Gateways...}
     */
    public void checkStarting(String region, String subject) {
        out.printf("Region: %s%n%n", region);
        out.println(subject);
    }

    /** A line a check prints as it goes, already formatted and indented by its reporter. */
    public void line(String line) {
        out.println(line);
    }

    /** @param verdict the passing message, such as {@code PASSED: Cognito is properly configured} */
    public void runPassed(String verdict) {
        out.printf("%n%s%n", RULE);
        out.println(verdict);
    }

    /**
     * @param verdict the failing message, such as {@code FAILED: Gateway validation issues found}
     * @param issues what the check found wrong, never empty
     */
    public void runFailed(String verdict, List<String> issues) {
        out.printf("%n%s%n", RULE);
        out.println(verdict);
        out.println(RULE);
        out.println("\nIssues:");
        issues.forEach(issue -> out.printf("  - %s%n", issue));
    }

    /**
     * A run that could not be made at all -- no configuration to read, or no region to read it
     * for -- as opposed to one whose checks failed.
     */
    public void runUnavailable(String reason) {
        out.printf("ERROR: %s%n", reason);
    }
}
