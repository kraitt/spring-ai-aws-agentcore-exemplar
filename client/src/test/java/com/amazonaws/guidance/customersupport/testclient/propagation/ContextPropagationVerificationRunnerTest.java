package com.amazonaws.guidance.customersupport.testclient.propagation;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.delegation.ExpectedDelegation;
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
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class ContextPropagationVerificationRunnerTest {

    private static final String SUPERVISOR_ARN = "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-abc";

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "%s",
              "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/order-abc",
              "personalization_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/personalization-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""".formatted(SUPERVISOR_ARN);

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every runtime the runner invoked, so the tests can see which agent it addressed. */
    private final List<String> invoked = new ArrayList<>();

    /** Every session id the runner opened, so the tests can see what should have travelled. */
    private final List<String> sessions = new ArrayList<>();

    /** Every log group the runner read, so the tests can see whose logs it looked at. */
    private final List<String> logGroupsRead = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    private RuntimeInvoker respondingInvoker(int status) {
        return new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String text) {
                invoked.add(runtimeArn);
                sessions.add(sessionId);
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), status,
                        "{\"response\":\"here are your orders\"}");
            }
        };
    }

    /** @param messages built from the session id, since matching it is what the check is for */
    private RuntimeLogs logging(Function<String, List<String>> messages) {
        return (logGroup, since, limit) -> {
            logGroupsRead.add(logGroup);
            return messages.apply(sessions.isEmpty() ? "" : sessions.getFirst());
        };
    }

    /** What a sub-agent logs when the gateway accepted the token it was handed. */
    private static final String HANDSHAKE = "Discovered 4 gateway tools: [orders___get_orders]";

    /** The line naming the customer and the session, which the sub-agent logs first. */
    private static String starting(String session) {
        return "OrderManagementAgent starting for customer cust001 in session " + session + "-session-order";
    }

    /** Logs showing everything arrived. */
    private RuntimeLogs healthy() {
        return logging(session -> List.of(starting(session), HANDSHAKE));
    }

    private ContextPropagationVerificationRunner runner(List<String> args, CustomerTokens tokens, RuntimeLogs logs,
            int status) {
        return new ContextPropagationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new ContextPropagationValidator(respondingInvoker(status), new ContextPropagationReporter(frame)),
                frame, tokens, (region, profile) -> logs, Duration.ZERO);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private ContextPropagationVerificationRunner check(String json, RuntimeLogs logs, String... extraArgs)
            throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = new ArrayList<>(List.of("--verify-context-propagation", "--test-config=" + configFile));
        args.addAll(List.of(extraArgs));
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", logs, 200);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyContextPropagationFlag() {
        var args = List.of("--verify-delegation-order");
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", healthy(), 200);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(invoked).isEmpty();
    }

    @Test
    void passesWhenEverythingReachedTheSubAgent() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Context Propagation")
            .contains("Checking the caller's context reaches the sub-agent...")
            .contains("    JWT received: true")
            .contains("    Customer ID found: true")
            .contains("    Session ID found: true")
            .contains("✓ Context reached the Order Management agent")
            .contains("PASSED: the caller's context reaches the sub-agent");
    }

    @Test
    void invokesTheSupervisorButReadsTheSubAgentsLogs() throws IOException {
        // The hop this check exists for: the supervisor is asked, and the answer comes from
        // the other end of the delegation.
        check(COMPLETE_CONFIG, healthy());

        assertThat(invoked).containsOnly(SUPERVISOR_ARN);
        assertThat(logGroupsRead).containsOnly("/aws/bedrock-agentcore/runtimes/order-abc-DEFAULT");
    }

    @Test
    void readsWhicheverSubAgentTheAgentOptionNames() throws IOException {
        check(COMPLETE_CONFIG, healthy(), "--agent=personalization");

        assertThat(logGroupsRead).containsOnly("/aws/bedrock-agentcore/runtimes/personalization-abc-DEFAULT");
        assertThat(output()).contains("Test: Context Propagation to Personalization");
    }

    @Test
    void defaultsToTheOrderAgent() throws IOException {
        check(COMPLETE_CONFIG, healthy());

        assertThat(output()).contains("Test: Context Propagation to Order Management");
    }

    @Test
    void rejectsAnAgentItDoesNotKnow() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy(), "--agent=billing");

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("Unknown agent 'billing'")
            .contains("order, personalization, product, troubleshooting, browser");
        assertThat(invoked).isEmpty();
    }

    @Test
    void resolvesEveryAgentTheDelegationChecksKnow() {
        // The same short names --verify-delegation-* uses, rather than a second vocabulary for
        // the same agents -- browser included, which this inherits from the delegation checks
        // knowing it rather than from a decision taken here.
        assertThat(ContextPropagationVerificationRunner.resolve("order"))
            .contains(ExpectedDelegation.ORDER_MANAGEMENT);
        assertThat(ContextPropagationVerificationRunner.resolve("troubleshooting"))
            .contains(ExpectedDelegation.TROUBLESHOOTING);
        assertThat(ContextPropagationVerificationRunner.resolve("browser")).contains(ExpectedDelegation.BROWSER);
        assertThat(ContextPropagationVerificationRunner.resolve("ORDER"))
            .contains(ExpectedDelegation.ORDER_MANAGEMENT);
    }

    @Test
    void failsWhenTheSessionDidNotTravel() throws IOException {
        // A supervisor that delegates under a session of its own: the delegation checks pass
        // and this one does not, which is the gap it exists to find.
        var otherSession = logging(session -> List.of(starting("some-other-session"), HANDSHAKE));

        var runner = check(COMPLETE_CONFIG, otherSession);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("    Session ID found: false")
            .contains("  - Session id did not reach the sub-agent");
    }

    @Test
    void failsWhenTheCustomerDidNotTravel() throws IOException {
        // The browser agent's line, which names the session and no customer.
        var anonymous = logging(session -> List.of("BrowserAgent starting in session " + session, HANDSHAKE));

        var runner = check(COMPLETE_CONFIG, anonymous);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Customer id did not reach the sub-agent");
    }

    @Test
    void failsWhenTheOnlyEvidenceOfAuthenticationIsALeakedToken() throws IOException {
        var leaky = logging(session -> List.of(starting(session),
                "Discovered 4 gateway tools with Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.abc"));

        var runner = check(COMPLETE_CONFIG, leaky);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("    JWT received: false")
            .contains("  - No evidence the sub-agent authenticated the caller");
    }

    @Test
    void reportsEveryThingThatDidNotArriveRatherThanTheFirst() throws IOException {
        var empty = logging(session -> List.of("Started", "Finished"));

        var runner = check(COMPLETE_CONFIG, empty);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - No evidence the sub-agent authenticated the caller")
            .contains("  - Customer id did not reach the sub-agent")
            .contains("  - Session id did not reach the sub-agent");
    }

    @Test
    void failsWhenTheSupervisorDidNotAnswer() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-context-propagation", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", healthy(), 403);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor invocation failed (HTTP 403)");
    }

    @Test
    void reportsAnEmptySubAgentLogWindowInItsOwnWords() throws IOException {
        // Distinct from the delegation checks' wording: nothing in the sub-agent's window is
        // consistent with it never having been called, which is a different check's business.
        var runner = check(COMPLETE_CONFIG, logging(session -> List.of()));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  No log events found in sub-agent logs")
            .contains("  - No log events found in sub-agent logs");
    }

    @Test
    void reportsUnreadableLogsAsAFailureToQuery() throws IOException {
        RuntimeLogs broken = (logGroup, since, limit) -> {
            throw new ResourceLookupException("Failed to query CloudWatch logs: log group does not exist");
        };

        var runner = check(COMPLETE_CONFIG, broken);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Failed to query sub-agent logs");
    }

    @Test
    void failsWhenTheConfigurationNamesNoSubAgentRuntime() throws IOException {
        // The supervisor is there and the sub-agent is not, which is particular to this check:
        // the delegation ones never need the sub-agent's own ARN.
        var runner = check("""
                {"aws_region": "eu-west-1", "supervisor_runtime_arn": "%s", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}"""
                .formatted(SUPERVISOR_ARN), healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Order Management runtime ARN not found in configuration");
        assertThat(invoked).isEmpty();
    }

    @Test
    void failsWhenTheConfigurationNamesNoSupervisorRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/order-abc",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor runtime ARN not found in configuration");
    }

    @Test
    void failsWhenTheTestCustomerCannotSignIn() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-context-propagation", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> {
            throw new AuthenticationException("Authentication failed: NotAuthorizedException");
        }, healthy(), 200);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Authentication failed: NotAuthorizedException");
        assertThat(invoked).isEmpty();
    }
}
