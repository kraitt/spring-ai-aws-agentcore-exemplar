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

class PersonalizationDelegationVerificationRunnerTest {

    private static final String SUPERVISOR_ARN = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/supervisor-abc";

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "%s",
              "personalization_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/personalization-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""".formatted(SUPERVISOR_ARN);

    /** What a supervisor that delegated as expected leaves behind. */
    private static final List<String> DELEGATING_LOGS = List.of("Received request {\"customer_id\": \"cust001\"}",
            "{\"tool_calls\": [{\"name\": \"personalization_tool\"}]}", "Returned browsing history");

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
                        "{\"response\":\"you have been browsing laptops\"}");
            }
        };
    }

    private RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> {
            logGroupsRead.add(logGroup);
            return messages;
        };
    }

    private PersonalizationDelegationVerificationRunner runner(List<String> args, CustomerTokens tokens,
            RuntimeLogs logs, int status) {
        return new PersonalizationDelegationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new DelegationValidator(respondingInvoker(status), new DelegationReporter(frame)), frame, tokens,
                (region, profile) -> logs, Duration.ZERO);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private PersonalizationDelegationVerificationRunner check(String json, RuntimeLogs logs) throws IOException {
        return check(json, logs, 200);
    }

    private PersonalizationDelegationVerificationRunner check(String json, RuntimeLogs logs, int status)
            throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-delegation-personalization", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", logs, status);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyDelegationPersonalizationFlag() {
        // Notably including the order delegation flag, which selects its own runner.
        var args = List.of("--verify-delegation-order");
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
        assertThat(output()).contains("Test: Personalization Delegation")
            .contains("Test: Supervisor Delegation to Personalization")
            .contains("Checking the supervisor delegates to the Personalization agent...")
            .contains("✓ Supervisor invoked successfully (HTTP 200)")
            .contains("  Looking for delegation to: personalization")
            .contains("    Tool call found: true")
            .contains("    Target tool called: true")
            .contains("✓ Delegation to Personalization verified")
            .contains("PASSED: supervisor delegates to the Personalization agent");
    }

    @Test
    void asksTheSupervisorAndNotTheSubAgent() throws IOException {
        check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(invoked).containsOnly(SUPERVISOR_ARN);
        assertThat(logGroupsRead).containsOnly("/aws/bedrock-agentcore/runtimes/supervisor-abc-DEFAULT");
    }

    @Test
    void asksTheQueryItsOwnScriptAsks() {
        assertThat(ExpectedDelegation.PERSONALIZATION.query())
            .isEqualTo("What are my preferences and browsing history?");
    }

    @Test
    void namesItsSessionWithoutTheSuffixTheOrderScriptAdds() throws IOException {
        check(COMPLETE_CONFIG, logging(DELEGATING_LOGS));

        assertThat(sessions).singleElement()
            .asString()
            .startsWith("test-delegation-personalization-")
            .doesNotEndWith("-session")
            .hasSizeGreaterThanOrEqualTo(33);
    }

    @Test
    void readsAWindowOpeningAtTheInvocation() {
        // Its script has no "buffer to catch all logs", so it cannot mistake a delegation an
        // earlier run provoked for this one's -- the one way it is stricter than the order
        // script.
        assertThat(ExpectedDelegation.PERSONALIZATION.logWindowBuffer()).isZero();
        assertThat(ExpectedDelegation.ORDER_MANAGEMENT.logWindowBuffer()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void waitsAsLongForLogsAsTheOrderCheck() {
        assertThat(ExpectedDelegation.PERSONALIZATION.logPropagationPause()).isEqualTo(Duration.ofSeconds(15));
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
    void failsWhenTheToolCalledWasTheOrderAgents() throws IOException {
        // The mirror of the order check's own case, and the reason both flags exist: a
        // supervisor that delegates everything to one sub-agent passes neither.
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
        // The personalization runtime's own ARN is beside the point: this check never
        // addresses it, so its absence is not what stops the run.
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "personalization_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/personalization-abc",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                logging(DELEGATING_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor runtime ARN not found in configuration");
        assertThat(invoked).isEmpty();
    }

    @Test
    void failsWhenTheTestCustomerCannotSignIn() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-delegation-personalization", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> {
            throw new AuthenticationException("Authentication failed: NotAuthorizedException");
        }, logging(DELEGATING_LOGS), 200);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Authentication failed: NotAuthorizedException");
        assertThat(invoked).isEmpty();
    }
}
