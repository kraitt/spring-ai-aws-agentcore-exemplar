package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderManagementVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/order_mgmt-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    private static final List<String> HEALTHY_LOGS = List.of("Validating Authorization header",
            "Invoked tool order_management_get_orders");

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Everything the runner signed in for, so the tests can see what it authenticated as. */
    private final List<String> signedIn = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return an invoker answering 200 to everything, without any HTTP */
    private static RuntimeInvoker respondingInvoker() {
        return new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String query) {
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), 200,
                        "{\"response\":\"ok\"}");
            }
        };
    }

    private CustomerTokens tokens() {
        return (region, profile, clientId, user) -> {
            signedIn.add("%s@%s as %s".formatted(clientId, region, user.email()));
            return "a-token";
        };
    }

    /**
     * @param args the command line, the config file's location aside
     * @param tokens how the runner signs in
     * @param logs what the runtime is said to have logged
     * @return a runner that neither authenticates, invokes nor reads logs for real
     */
    private OrderManagementVerificationRunner runner(List<String> args, CustomerTokens tokens, RuntimeLogs logs) {
        return new OrderManagementVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new SubAgentValidator(respondingInvoker(), new SubAgentReporter(frame)), frame, tokens,
                (region, profile) -> logs, Duration.ZERO);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private OrderManagementVerificationRunner check(String json, CustomerTokens tokens, RuntimeLogs logs)
            throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-order-management", "--test-config=" + configFile);
        var runner = runner(args, tokens, logs);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    private static RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> messages;
    }

    @Test
    void doesNothingWithoutTheVerifyOrderManagementFlag() {
        var runner = runner(List.of("--agent=order"), tokens(), logging(HEALTHY_LOGS));

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(signedIn).isEmpty();
    }

    @Test
    void doesNothingWhenAnInfrastructureCheckWasSelectedInstead() {
        var runner = runner(List.of("--verify-stacks"), tokens(), logging(HEALTHY_LOGS));

        runner.run("--verify-stacks");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAWorkingAgent() throws IOException {
        var runner = check(COMPLETE_CONFIG, tokens(), logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Order Management Agent")
            .contains("Region: eu-west-1")
            .contains("Checking the Order Management agent...")
            .contains("Test 1: Order Management Runtime Invocation")
            .contains("Test 2: Order Management Gateway Tool Usage")
            .contains("PASSED: Order Management agent is working");
    }

    @Test
    void signsInAsTheConfiguredTestUserAgainstTheConfiguredClient() throws IOException {
        check(COMPLETE_CONFIG, tokens(), logging(HEALTHY_LOGS));

        assertThat(signedIn).containsExactly("client-1@eu-west-1 as a@example.com");
    }

    @Test
    void failsAndListsTheIssuesFound() throws IOException {
        var runner = check(COMPLETE_CONFIG, tokens(), logging(List.of("Started", "Finished")));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("FAILED: Order Management agent issues found")
            .contains("  - No evidence of tool/gateway usage in logs");
    }

    @Test
    void failsWhenTheConfigurationNamesNoRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""", tokens(),
                logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Order Management runtime ARN not found in configuration");
        assertThat(signedIn).isEmpty();
    }

    @Test
    void failsWhenTheConfigurationNamesNoAppClient() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1",
                 "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/order_mgmt-abc",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""", tokens(),
                logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - App Client ID not found in configuration");
    }

    @Test
    void failsWhenTheConfigurationHoldsNoTestUser() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1",
                 "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/order_mgmt-abc",
                 "cognito_client_id": "client-1"}""", tokens(), logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Test user not found in configuration");
    }

    @Test
    void reportsALoginThePoolRejected() throws IOException {
        CustomerTokens rejecting = (region, profile, clientId, user) -> {
            throw new AuthenticationException("Authentication failed for a@example.com: Incorrect username or password");
        };

        var runner = check(COMPLETE_CONFIG, rejecting, logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output())
            .contains("  - Authentication failed for a@example.com: Incorrect username or password");
    }

    @Test
    void reportsAMissingConfigurationRatherThanCheckingNothing() {
        var absent = tempDir.resolve("absent.json");
        var args = List.of("--verify-order-management", "--test-config=" + absent);
        var runner = runner(args, tokens(), logging(HEALTHY_LOGS));

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("ERROR: Configuration file not found").contains("--setup");
    }
}
