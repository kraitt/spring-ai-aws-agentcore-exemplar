package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;
import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Prints the setup step's progress and its configuration summary.
 *
 * <p>
 * The rules are 60 columns -- narrower than the 70 the scenario harness uses, which keeps the
 * two modes' output distinguishable at a glance in a shared terminal scrollback. This class
 * decides nothing; it renders what it is handed.
 */
@Component
public class SetupReporter {

    private static final String RULE = "=".repeat(60);

    /** How much of an ARN the progress lines show. */
    private static final int VALUE_PREVIEW_LENGTH = 50;

    private final PrintStream out;

    /**
     * Wired by Spring against standard output.
     * <p>
     * Spring picks this one because it is the only no-arg constructor and {@link PrintStream}
     * is not a bean; tests use the other and supply their own stream.
     */
    public SetupReporter() {
        this(System.out);
    }

    public SetupReporter(PrintStream out) {
        this.out = out;
    }

    public void runStarting(String region) {
        out.println(RULE);
        out.println("Test Setup: Extracting Configuration");
        out.println(RULE);
        out.printf("Region: %s%n%n", region);
    }

    public void collectionStarting() {
        out.println("Extracting stack outputs...");
    }

    public void outputFound(StackOutput output, String value) {
        out.printf("  ✓ %s: %s%n", output.configKey(), preview(value));
    }

    /** A stack that could not be read; the run continues without its outputs. */
    public void stackUnavailable(String stackName, String reason) {
        out.printf("  ⚠ Warning: Could not extract outputs from %s: %s%n", stackName, reason);
    }

    public void testUserLookupSkipped() {
        out.println("⚠ Warning: Cognito User Pool ID not found, skipping test user setup");
    }

    public void testUserLookupStarting(String location) {
        out.printf("%nUsing existing test users from %s...%n", location);
    }

    public void testUserSelected(TestUsersConfig.TestUser user) {
        out.printf("✓ Using test user: %s (customer_id: %s)%n", user.email(), user.customerId());
    }

    public void testUserUnavailable(String reason) {
        out.printf("⚠ Error: Could not load test users config: %s%n", reason);
        out.println("Run --setup-test-users to generate test users, "
                + "or pass --config with the location of an existing file.");
    }

    /** @param missing the required fields validation found absent, never empty */
    public void configurationIncomplete(List<String> missing) {
        out.printf("%n%s%n⚠ Configuration Incomplete!%n%s%n%n", RULE, RULE);
        out.println("Missing required fields:");
        missing.forEach(field -> out.printf("  • %s%n", field));
        out.println("\nPlease ensure all stacks are deployed successfully.");
    }

    public void renderSummary(SetupConfig config) {
        out.printf("%n%s%nConfiguration Summary%n%s%n", RULE, RULE);
        out.printf("Region: %s%n", orNotAvailable(config.awsRegion()));
        for (StackOutput.Group group : StackOutput.Group.values()) {
            out.printf("%n%s:%n", group.heading());
            for (StackOutput output : StackOutput.values()) {
                if (output.group() == group) {
                    out.printf("  • %s: %s%n", output.label(), config.value(output).orElse("N/A"));
                }
            }
        }
        out.printf("%nTest User:%n");
        var user = config.testUser();
        out.printf("  • Username: %s%n", user == null ? "N/A" : orNotAvailable(user.email()));
        out.printf("  • Customer ID: %s%n", user == null ? "N/A" : orNotAvailable(user.customerId()));
    }

    public void runSucceeded(Path configPath) {
        out.printf("%n%s%n✓ Setup completed successfully!%n%s%n%n", RULE, RULE);
        out.printf("Configuration saved to: %s%n", configPath);
        out.println("\nNext steps:");
        out.println("  1. Run the supervisor scenarios: java -jar client/target/client-1.0.0.jar");
        out.println("  2. Or check the deployment: ./scripts/check-infrastructure.sh");
    }

    public void runFailed(String reason) {
        out.printf("%n%s%n✗ Setup failed!%n%s%n%n", RULE, RULE);
        out.printf("Error: %s%n", reason);
    }

    /**
     * @param value an output value, typically an ARN
     * @return its first {@value #VALUE_PREVIEW_LENGTH} characters, elided when there are more.
     * The ellipsis is conditional: appending it unconditionally would make short values such
     * as a memory id look truncated when they are complete
     */
    private static String preview(String value) {
        return value.length() <= VALUE_PREVIEW_LENGTH ? value
                : value.substring(0, VALUE_PREVIEW_LENGTH) + "...";
    }

    private static String orNotAvailable(String value) {
        return value == null || value.isBlank() ? "N/A" : value;
    }
}
