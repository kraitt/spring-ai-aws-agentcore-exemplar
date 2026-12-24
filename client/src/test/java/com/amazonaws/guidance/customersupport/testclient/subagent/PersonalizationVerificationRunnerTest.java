package com.amazonaws.guidance.customersupport.testclient.subagent;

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

class PersonalizationVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "personalization_runtime_arn":
                  "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/personalization-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    private static final List<String> HEALTHY_LOGS = List.of("Validating Authorization header",
            "Invoked tool personalization_get_preferences");

    private static final String ANSWER = "{\"response\":\"You might like the ProMax Laptop\"}";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Everything the runner signed in for, so the tests can see what it authenticated as. */
    private final List<String> signedIn = new ArrayList<>();

    /** Every runtime the runner invoked, so the tests can see which agent it reached for. */
    private final List<String> invoked = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @param body what every invocation answers with */
    private RuntimeInvoker respondingInvoker(String body) {
        return new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String query) {
                invoked.add(runtimeArn);
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), 200,
                        body);
            }
        };
    }

    private CustomerTokens tokens() {
        return (region, profile, clientId, user) -> {
            signedIn.add("%s@%s as %s".formatted(clientId, region, user.email()));
            return "a-token";
        };
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private PersonalizationVerificationRunner check(String json, String responseBody, RuntimeLogs logs)
            throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-personalization", "--test-config=" + configFile);
        var runner = new PersonalizationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new SubAgentValidator(respondingInvoker(responseBody), new SubAgentReporter(frame)), frame, tokens(),
                (region, profile) -> logs, Duration.ZERO);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    private static RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> messages;
    }

    @Test
    void doesNothingWithoutTheVerifyPersonalizationFlag() {
        var args = List.of("--verify-order-management");
        var runner = new PersonalizationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new SubAgentValidator(respondingInvoker("{}"), new SubAgentReporter(frame)), frame, tokens(),
                (region, profile) -> logging(HEALTHY_LOGS), Duration.ZERO);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(signedIn).isEmpty();
    }

    @Test
    void passesAWorkingAgent() throws IOException {
        var runner = check(COMPLETE_CONFIG, ANSWER, logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Personalization Agent")
            .contains("Checking the Personalization agent...")
            .contains("Test 1: Personalization Runtime Invocation")
            .contains("✓ Response length: %d characters".formatted(ANSWER.length()))
            .contains("Test 2: Personalization Gateway Tool Usage")
            .contains("PASSED: Personalization agent is working");
    }

    @Test
    void invokesThePersonalizationRuntimeTheConfigurationNames() throws IOException {
        check(COMPLETE_CONFIG, ANSWER, logging(HEALTHY_LOGS));

        assertThat(invoked)
            .containsOnly("arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/personalization-abc");
        assertThat(signedIn).containsExactly("client-1@eu-west-1 as a@example.com");
    }

    @Test
    void asksTheQueriesItsOwnScriptAsks() {
        assertThat(ExpectedSubAgent.PERSONALIZATION.invocationQuery())
            .isEqualTo("What products would you recommend based on my browsing history?");
        assertThat(ExpectedSubAgent.PERSONALIZATION.toolQuery())
            .isEqualTo("What are my preferences and recent browsing history?");
    }

    @Test
    void failsAnAnswerTooShortToBeOne() throws IOException {
        var runner = check(COMPLETE_CONFIG, "{\"r\":1}", logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Response too short");
    }

    @Test
    void failsWhenTheConfigurationNamesNoPersonalizationRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                "{\"response\":\"long enough to pass\"}", logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Personalization runtime ARN not found in configuration");
    }

    @Test
    void failsWhenNothingInTheLogsShowsTheAgentWorking() throws IOException {
        var runner = check(COMPLETE_CONFIG, "{\"response\":\"long enough to pass\"}",
                logging(List.of("Started", "Finished")));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - No evidence of tool/gateway usage in logs");
    }

    @Test
    void passesEvenWhenTheLogsLookLikeALeak() throws IOException {
        // Its script never looks for one, so neither does this: the line is not printed and
        // the check does not fail. The order management check does both.
        var leaky = logging(List.of("Invoked tool with header Authorization: Bearer eyJhbGciOi"));

        var runner = check(COMPLETE_CONFIG, "{\"response\":\"long enough to pass\"}", leaky);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).doesNotContain("No sensitive data").contains("PASSED: Personalization agent is working");
    }
}
