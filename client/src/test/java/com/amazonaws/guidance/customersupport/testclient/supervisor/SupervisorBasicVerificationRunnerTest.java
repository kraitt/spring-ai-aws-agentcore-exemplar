package com.amazonaws.guidance.customersupport.testclient.supervisor;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SupervisorBasicVerificationRunnerTest {

    private static final String SUPERVISOR_ARN = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/supervisor-abc";

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "%s",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""".formatted(SUPERVISOR_ARN);

    private static final String AN_ANSWER = "{\"response\":\"Your recent order was delivered on 10/25/24.\"}";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every runtime the runner invoked, so the tests can see which agent it addressed. */
    private final List<String> invoked = new ArrayList<>();

    /** Everything the runner asked, so the tests can see what it sent and how. */
    private final List<String> asked = new ArrayList<>();

    /** The payload field each invocation was keyed by, which differs by agent. */
    private final List<RuntimeInvoker.Payload> payloads = new ArrayList<>();

    /** Every session id the runner opened, so the tests can see how it named them. */
    private final List<String> sessions = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return an invoker answering with the given status and body, without any HTTP */
    private RuntimeInvoker respondingInvoker(int status, String body) {
        return new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String text) {
                invoked.add(runtimeArn);
                asked.add(text);
                payloads.add(payload);
                sessions.add(sessionId);
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), status,
                        body);
            }
        };
    }

    private SupervisorBasicVerificationRunner runner(List<String> args, CustomerTokens tokens, int status,
            String body) {
        var mapper = new ObjectMapper();
        return new SupervisorBasicVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(mapper),
                new SupervisorBasicValidator(respondingInvoker(status, body), new SupervisorBasicReporter(frame),
                        mapper),
                frame, tokens);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private SupervisorBasicVerificationRunner check(String json, String body) throws IOException {
        return check(json, 200, body);
    }

    private SupervisorBasicVerificationRunner check(String json, int status, String body) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-supervisor-basic", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", status, body);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifySupervisorBasicFlag() {
        var args = List.of("--verify-delegation-order");
        var runner = runner(args, (region, profile, clientId, user) -> "a-token", 200, AN_ANSWER);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(invoked).isEmpty();
    }

    @Test
    void passesASupervisorThatAnswered() throws IOException {
        var runner = check(COMPLETE_CONFIG, AN_ANSWER);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Supervisor Basic")
            .contains("Checking the supervisor answers...")
            .contains("Test: Supervisor Simple Query")
            .contains("✓ Status: HTTP 200")
            .contains("✓ Response is valid")
            .contains("PASSED: supervisor is answering");
    }

    @Test
    void asksTheQueryAndSendsThePayloadFieldItsOwnScriptDoes() throws IOException {
        check(COMPLETE_CONFIG, AN_ANSWER);

        assertThat(invoked).containsOnly(SUPERVISOR_ARN);
        assertThat(asked).containsExactly("What is the status of my recent orders?");
        // Its script calls the argument "query", but the helper renames it to "prompt" for a
        // supervisor ARN -- and prompt is the only field the supervisor reads.
        assertThat(payloads).containsOnly(RuntimeInvoker.Payload.PROMPT);
    }

    @Test
    void namesItsSessionAsItsOwnScriptDoes() throws IOException {
        check(COMPLETE_CONFIG, AN_ANSWER);

        assertThat(sessions).singleElement()
            .asString()
            .startsWith("test-supervisor-basic-")
            .endsWith("-session")
            .hasSizeGreaterThanOrEqualTo(33);
    }

    @Test
    void readsWhatCameBackAndNotWhatWasLogged() throws IOException {
        // The one supervisor check that needs no CloudWatch: a body shaped like an answer is
        // enough, so it passes where the delegation checks cannot.
        var runner = check(COMPLETE_CONFIG, AN_ANSWER);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).doesNotContain("Waiting for logs").doesNotContain("Querying CloudWatch");
    }

    @Test
    void failsWhenTheSupervisorDidNotAnswer() throws IOException {
        var runner = check(COMPLETE_CONFIG, 403, "{\"message\":\"Forbidden\"}");

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  Error response: {\"message\":\"Forbidden\"}")
            .contains("  - Runtime invocation failed (HTTP 403)");
    }

    @Test
    void failsOnA200CarryingSomethingOtherThanAnAnswer() throws IOException {
        // The case this check exists for: the runtime is up and authenticating, and what it
        // hands back is still not an answer.
        var runner = check(COMPLETE_CONFIG, "{\"error\":\"the model timed out\"}");

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("✓ Status: HTTP 200")
            .doesNotContain("✓ Response is valid")
            .contains("  - Invalid response: Response contains error: the model timed out");
    }

    @Test
    void failsOnAnEmptyBodyBehindA200() throws IOException {
        var runner = check(COMPLETE_CONFIG, "");

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Invalid response: Response body is empty");
    }

    @Test
    void failsWhenTheConfigurationNamesNoSupervisorRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                AN_ANSWER);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Supervisor runtime ARN not found in configuration");
        assertThat(invoked).isEmpty();
    }

    @Test
    void failsWhenTheConfigurationNamesNoAppClient() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "supervisor_runtime_arn": "%s",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}"""
                .formatted(SUPERVISOR_ARN), AN_ANSWER);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - App Client ID not found in configuration");
        assertThat(invoked).isEmpty();
    }

    @Test
    void failsWhenTheTestCustomerCannotSignIn() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-supervisor-basic", "--test-config=" + configFile);
        var runner = runner(args, (region, profile, clientId, user) -> {
            throw new AuthenticationException("Authentication failed: NotAuthorizedException");
        }, 200, AN_ANSWER);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Authentication failed: NotAuthorizedException");
        assertThat(invoked).isEmpty();
    }
}
