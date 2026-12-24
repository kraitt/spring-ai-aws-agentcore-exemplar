package com.amazonaws.guidance.customersupport.testclient.delegation;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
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

class OrderDelegationVerificationRunnerTest {

    private static final String SUPERVISOR_ARN = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/supervisor-abc";

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "%s",
              "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/order_mgmt-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""".formatted(SUPERVISOR_ARN);

    /** What a supervisor that delegated as expected leaves behind. */
    private static final List<String> DELEGATING_LOGS = List.of("Received request {\"customer_id\": \"cust001\"}",
            "{\"tool_calls\": [{\"name\": \"order_management_tool\"}]}", "Returned 3 orders");

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every runtime the runner invoked, so the tests can see which agent it addressed. */
    private final List<String> invoked = new ArrayList<>();

    /** The payload field each invocation was keyed by, which differs by agent. */
    private final List<RuntimeInvoker.Payload> payloads = new ArrayList<>();

    /** Every log group the runner read, so the tests can see whose logs it looked at. */
    private final List<String> logGroupsRead = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return an invoker answering with the given status, without any HTTP */
    private RuntimeInvoker respondingInvoker(int status) {
        return new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String text) {
                invoked.add(runtimeArn);
                payloads.add(payload);
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), status,
                        "{\"response\":\"here are your recent orders\"}");
            }
        };
    }

    private RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> {
            logGroupsRead.add(logGroup);
            return messages;
        };
    }

    private OrderDelegationVerificationRunner runner(List<String> args, CustomerTokens tokens, RuntimeLogs logs,
            int status) {
        return new OrderDelegationVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new DelegationValidator(respondingInvoker(status), new DelegationReporter(frame)), frame, tokens,
                (region, profile) -> logs, Duration.ZERO);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private OrderDelegationVerificationRunner check(String json, RuntimeLogs logs) throws IOException {
        return check(json, logs, 200);
    }

    private OrderDelegationVerificationRunner check(String json, RuntimeLogs logs, int status) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-delegation-order", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", logs, status);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyDelegationOrderFlag() {
        var args = List.of("--verify-order-management");
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", logging(DELEGATING_LOGS), 200);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(invoked).isEmpty();
    }

    @Test
    void passesASupervisorThatDelegated() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Order Management Delegation")
            .contains("Test: Supervisor Delegation to Order Management")
            .contains("Checking the supervisor delegates to the Order Management agent...")
            .contains("✓ Supervisor invoked successfully (HTTP 200)")
            .contains("  Looking for delegation to: order")
            .contains("    Tool call found: true")
            .contains("    Target tool called: true")
            .contains("✓ Delegation to Order Management verified")
            .contains("PASSED: supervisor delegates to the Order Management agent");
    }

    @Test
    void passesASupervisorThatLoggedTheJavaHandover() throws IOException {
        // End to end over the whole path the live check runs: the order agent's runtime name
        // is read out of the configuration's order_mgmt_runtime_arn, handed down to the
        // evidence, and found in the supervisor's handover line. This is the case that failed
        // against the deployment while the delegation itself was working.
        var javaLogs = List.of("c.a.g.c.s.a.SupervisorAgentController : customerId = cust001",
                "c.a.g.c.s.tools.OrderManagementTool : query = show my order history",
                "c.a.g.c.s.tools.SubAgentToolSupport : Calling runtime order_mgmt-abc at "
                        + "https://bedrock-agentcore.eu-west-1.amazonaws.com/runtimes/arn%3Aaws%3A...");

        var runner = check(COMPLETE_CONFIG, logging(javaLogs));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("    Tool call found: true")
            .contains("    Target tool called: true")
            .contains("PASSED: supervisor delegates to the Order Management agent");
    }

    @Test
    void failsOnAColdStartThatDelegatedNothing() throws IOException {
        // SubAgentTool logs this from its constructor, so a container that restarted inside
        // the log window emits it for all four agents without any delegation having happened.
        // It must not be mistaken for one.
        var coldStart = List.of("c.a.g.c.s.tools.OrderManagementTool : order management tool "
                + "invoking runtimes in region eu-west-1",
                "c.a.g.c.s.tools.PersonalizationTool : personalization tool invoking runtimes in region eu-west-1");

        var runner = check(COMPLETE_CONFIG, logging(coldStart));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("    Tool call found: false")
            .contains("  - No tool call to sub-agent found in logs");
    }

    @Test
    void failsWhenTheHandoverNamedAnotherAgentsRuntime() throws IOException {
        var elsewhere = logging(List.of("Calling runtime personalization-abc at https://x"));

        var runner = check(COMPLETE_CONFIG, elsewhere);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("    Tool call found: true")
            .contains("    Target tool called: false")
            .contains("  - Target tool not called in logs");
    }

    @Test
    void asksTheSupervisorAndNotTheSubAgent() throws IOException {
        // The whole point of this check as against --verify-order-management: the order agent
        // is never addressed, and whether it was reached is read out of the supervisor's logs.
        check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(invoked).containsOnly(SUPERVISOR_ARN);
        assertThat(logGroupsRead).containsOnly("/aws/bedrock-agentcore/runtimes/supervisor-abc-DEFAULT");
    }

    @Test
    void sendsThePromptFieldTheSupervisorReads() throws IOException {
        // The sub-agents are sent a "query"; the supervisor reads "prompt" and would see an
        // empty one otherwise, then answer without delegating to anything.
        check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(payloads).containsOnly(RuntimeInvoker.Payload.PROMPT);
    }

    @Test
    void asksTheQueryItsOwnScriptAsks() {
        assertThat(ExpectedDelegation.ORDER_MANAGEMENT.query())
            .isEqualTo("Show me my order history and current order status");
    }

    @Test
    void waitsLongerForLogsThanAnySubAgentCheck() {
        assertThat(ExpectedDelegation.ORDER_MANAGEMENT.logPropagationPause()).isEqualTo(Duration.ofSeconds(15));
    }

    @Test
    void opensSessionsAgentCoreWillAcceptWithTheSuffixItsOwnScriptUses() {
        // Unlike the sub-agent scripts, this one's own name already clears AgentCore's
        // 33-character minimum; the UUID is here so two runs in the same second cannot end up
        // sharing a session. The trailing "-session" is the script's, and only this script's.
        assertThat(DelegationValidator.sessionId(ExpectedDelegation.ORDER_MANAGEMENT.sessionPrefix(),
                ExpectedDelegation.ORDER_MANAGEMENT.sessionSuffix())).hasSizeGreaterThanOrEqualTo(33)
            .startsWith("test-delegation-order-")
            .endsWith("-session");
    }

    @Test
    void readsAWindowOpeningBeforeTheInvocation() {
        // Its script's "1 minute buffer to catch all logs", which the personalization one
        // does not have.
        assertThat(ExpectedDelegation.ORDER_MANAGEMENT.logWindowBuffer()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void failsWhenTheSupervisorDidNotAnswer() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(DELEGATING_LOGS), 403);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor invocation failed (HTTP 403)");
    }

    @Test
    void failsWhenTheLogsShowNoToolCallAtAll() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(List.of("Received request", "Answered in 4s")));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - No tool call to sub-agent found in logs");
    }

    @Test
    void failsWhenTheToolCalledWasAnotherAgents() throws IOException {
        var elsewhere = logging(List.of("{\"tool_calls\": [{\"name\": \"personalization_tool\"}]}"));

        var runner = check(COMPLETE_CONFIG, elsewhere);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("    Tool call found: true")
            .contains("    Target tool called: false")
            .contains("  - Target tool not called in logs");
    }

    @Test
    void reportsAnEmptyLogWindowAsAFailureToQueryRatherThanToDelegate() throws IOException {
        // Which is what the script does: its helper returns (False, {}) either way, and the
        // assertion that fires first blames the query.
        var runner = check(COMPLETE_CONFIG, logging(List.of()));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  No log events found").contains("  - Failed to query delegation logs");
    }

    @Test
    void reportsUnreadableLogsAsAFailureToQuery() throws IOException {
        RuntimeLogs broken = (logGroup, since, limit) -> {
            throw new ResourceLookupException("Failed to query CloudWatch logs: log group does not exist");
        };

        var runner = check(COMPLETE_CONFIG, broken);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  Failed to query logs: Failed to query CloudWatch logs: log group does not exist")
            .contains("  - Failed to query delegation logs");
    }

    @Test
    void failsWhenTheConfigurationNamesNoSupervisorRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                logging(DELEGATING_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor runtime ARN not found in configuration");
        assertThat(invoked).isEmpty();
    }

    @Test
    void failsWhenTheTestCustomerCannotSignIn() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-delegation-order", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> {
            throw new AuthenticationException("Authentication failed: NotAuthorizedException");
        }, logging(DELEGATING_LOGS), 200);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Authentication failed: NotAuthorizedException");
        assertThat(invoked).isEmpty();
    }
}
