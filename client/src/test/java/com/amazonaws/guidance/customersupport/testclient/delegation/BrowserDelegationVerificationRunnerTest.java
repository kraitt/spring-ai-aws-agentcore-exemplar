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

class BrowserDelegationVerificationRunnerTest {

    private static final String SUPERVISOR_ARN = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/supervisor-abc";

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "%s",
              "browser_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/browser-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""".formatted(SUPERVISOR_ARN);

    /** What a supervisor that delegated as expected leaves behind. */
    private static final List<String> DELEGATING_LOGS = List.of("Received request {\"customer_id\": \"cust001\"}",
            "{\"tool_calls\": [{\"name\": \"browser_tool\"}]}", "Relaying 1 screenshot(s) to the answer");

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every runtime the runner invoked, so the tests can see which agent it addressed. */
    private final List<String> invoked = new ArrayList<>();

    /** Every session id the runner opened, so the tests can see how it named them. */
    private final List<String> sessions = new ArrayList<>();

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
                sessions.add(sessionId);
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), status,
                        "{\"response\":\"the page describes Amazon Bedrock AgentCore\"}");
            }
        };
    }

    private RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> {
            logGroupsRead.add(logGroup);
            return messages;
        };
    }

    private BrowserDelegationVerificationRunner runner(List<String> args, CustomerTokens tokens, RuntimeLogs logs,
            int status) {
        return new BrowserDelegationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new DelegationValidator(respondingInvoker(status), new DelegationReporter(frame)), frame, tokens,
                (region, profile) -> logs, Duration.ZERO);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private BrowserDelegationVerificationRunner check(String json, RuntimeLogs logs) throws IOException {
        return check(json, logs, 200);
    }

    private BrowserDelegationVerificationRunner check(String json, RuntimeLogs logs, int status) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-delegation-browser", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", logs, status);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyDelegationBrowserFlag() {
        // Notably including the other four delegation flags, which select their own runners.
        var args = List.of("--verify-delegation-troubleshooting");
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
        assertThat(output()).contains("Test: Browser Delegation")
            .contains("Test: Supervisor Delegation to Browser")
            .contains("Checking the supervisor delegates to the Browser agent...")
            .contains("✓ Supervisor invoked successfully (HTTP 200)")
            .contains("  Looking for delegation to: browser")
            .contains("    Tool call found: true")
            .contains("    Target tool called: true")
            .contains("✓ Delegation to Browser verified")
            .contains("PASSED: supervisor delegates to the Browser agent");
    }

    @Test
    void recognisesTheJavaSupervisorsHandoverLine() throws IOException {
        // What this repository's supervisor actually logs: no tool_calls anywhere, only
        // SubAgentToolSupport naming the runtime it is POSTing to. The runtime name comes out
        // of browser_runtime_arn in the configuration.
        var handover = logging(List.of("Received request",
                "Calling runtime browser-abc at https://bedrock-agentcore.eu-west-1.amazonaws.com/runtimes/x"));

        var runner = check(COMPLETE_CONFIG, handover);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("    Target tool called: true");
    }

    @Test
    void asksTheSupervisorAndNotTheSubAgent() throws IOException {
        check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(invoked).containsOnly(SUPERVISOR_ARN);
        assertThat(logGroupsRead).containsOnly("/aws/bedrock-agentcore/runtimes/supervisor-abc-DEFAULT");
    }

    @Test
    void asksForAPageByItsWebAddress() {
        // captureWebPage is advertised for a customer who names a web address, in its own tool
        // description and in the supervisor's system prompt alike -- see the note on the
        // troubleshooting query for what asking outside an agent's scope costs.
        assertThat(ExpectedDelegation.BROWSER.query())
            .isEqualTo("Open https://aws.amazon.com/bedrock/agentcore/ and tell me what the page shows");
    }

    @Test
    void namesItsSessionWithoutTheSuffixTheOrderScriptAdds() throws IOException {
        check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(sessions).singleElement()
            .asString()
            .startsWith("test-delegation-browser-")
            .doesNotEndWith("-session")
            .hasSizeGreaterThanOrEqualTo(33);
    }

    @Test
    void readsAWindowOpeningAtTheInvocation() {
        // As the personalization, product and troubleshooting checks do, and unlike the order
        // one, whose minute of buffer can still hold an earlier run's delegation.
        assertThat(ExpectedDelegation.BROWSER.logWindowBuffer()).isZero();
    }

    @Test
    void waitsAsLongForLogsAsTheOtherDelegationChecks() {
        assertThat(ExpectedDelegation.BROWSER.logPropagationPause()).isEqualTo(Duration.ofSeconds(15));
    }

    @Test
    void failsWhenTheSupervisorDidNotAnswer() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(DELEGATING_LOGS), 403);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor invocation failed (HTTP 403)");
    }

    @Test
    void failsWhenTheLogsShowNoToolCallAtAll() throws IOException {
        // The likeliest real failure for this query: the supervisor describes the page from
        // what the model already knows rather than opening it.
        var runner = check(COMPLETE_CONFIG, logging(List.of("Received request", "Answered in 4s")));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - No tool call to sub-agent found in logs");
    }

    @Test
    void failsWhenTheToolCalledWasAnotherAgents() throws IOException {
        var elsewhere = logging(List.of("{\"tool_calls\": [{\"name\": \"order_management_tool\"}]}"));

        var runner = check(COMPLETE_CONFIG, elsewhere);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("    Tool call found: true")
            .contains("    Target tool called: false")
            .contains("  - Target tool not called in logs");
    }

    @Test
    void reportsAnEmptyLogWindowAsAFailureToQueryRatherThanToDelegate() throws IOException {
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
        assertThat(output()).contains("  - Failed to query delegation logs");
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
        var args = List.of("--verify-delegation-browser", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> {
            throw new AuthenticationException("Authentication failed: NotAuthorizedException");
        }, logging(DELEGATING_LOGS), 200);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Authentication failed: NotAuthorizedException");
        assertThat(invoked).isEmpty();
    }
}
