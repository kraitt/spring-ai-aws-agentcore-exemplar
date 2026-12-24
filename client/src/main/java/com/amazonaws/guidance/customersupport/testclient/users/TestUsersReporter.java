package com.amazonaws.guidance.customersupport.testclient.users;

import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Prints the test user setup's progress and its summary.
 *
 * <p>
 * The rules are 70 columns -- wider than the 60 the infrastructure checks use, which keeps the
 * two modes' output distinguishable at a glance in a shared terminal scrollback. This class
 * decides nothing; it renders what it is handed.
 */
@Component
public class TestUsersReporter {

    private static final String RULE = "=".repeat(70);

    private final PrintStream out;

    /**
     * Wired by Spring against standard output.
     * <p>
     * Spring picks this one because it is the only no-arg constructor and {@link PrintStream} is
     * not a bean; tests use the other and supply their own stream.
     */
    public TestUsersReporter() {
        this(System.out);
    }

    public TestUsersReporter(PrintStream out) {
        this.out = out;
    }

    public void runStarting(String region) {
        out.println(RULE);
        out.println("Customer Support Assistant - Test User Setup");
        out.println(RULE);
        out.printf("Region: %s%n", region);
    }

    public void outputsStarting(String stackName) {
        out.printf("📦 Reading CDK outputs from stack: %s%n", stackName);
    }

    public void outputsFound(String userPoolId, String clientId, String runtimeArn) {
        out.println("✅ Found CDK outputs:");
        out.printf("   User Pool ID: %s%n", userPoolId);
        out.printf("   Client ID: %s%n", clientId);
        out.printf("   Runtime ARN: %s%n", runtimeArn);
    }

    /** @param missing the outputs the stack did not publish, never empty */
    public void outputsMissing(List<String> missing) {
        out.println("❌ Missing required CDK outputs. Stack may not be deployed.");
        missing.forEach(output -> out.printf("   • %s%n", output));
    }

    public void creationStarting(int count) {
        out.printf("%n📝 Creating %d test users...%n", count);
    }

    public void customerStarting(TestCustomer customer) {
        out.printf("%n👤 Creating user: %s (customer_id: %s)%n", customer.email(), customer.customerId());
    }

    public void customerCreated() {
        out.println("   ✅ User created successfully");
    }

    public void customerPasswordUpdated() {
        out.println("   ℹ️  User already exists, password updated");
    }

    public void customerFailed(String reason) {
        out.printf("   ❌ Failed to create/update user: %s%n", reason);
    }

    /**
     * @param location where the users being kept were read from. Printed instead of the
     * creation lines under {@code --config-only}, so a run that touched no user pool cannot be
     * mistaken for one that did
     */
    public void creationSkipped(String location, int count) {
        out.printf("%n📝 Keeping the %d users already in %s%n", count, location);
    }

    public void configWritten(Path destination) {
        out.printf("%n💾 Configuration saved to: %s%n", destination);
        out.println("   Test scripts can now use this configuration");
    }

    /**
     * @param ready how many customers the pool now holds as configured
     * @param total how many were attempted
     */
    public void renderSummary(int ready, int total) {
        out.printf("%n%s%n", RULE);
        // A tick only when every user is ready: heading this line with one however many
        // failed would read as success at exactly the moment it is not.
        out.printf("%s Setup complete: %d/%d users ready%n", ready == total ? "✅" : "⚠", ready, total);
        out.println(RULE);
        out.println("\nNext steps:");
        out.println("  1. Run the supervisor scenarios: java -jar client/target/supervisor-test-client-1.0.0.jar");
        out.println("  2. Add more users by editing TestCustomer.roster()");
        out.println(RULE);
    }

    public void runFailed(String reason) {
        out.printf("%n%s%n❌ Setup failed!%n%s%n%n", RULE, RULE);
        out.printf("Error: %s%n", reason);
    }
}
