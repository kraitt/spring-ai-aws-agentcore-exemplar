package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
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

class BrowserVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "browser_runtime_arn":
                  "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/browser-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    /** What the browser agent actually logs while it works, logger names included. */
    private static final List<String> HEALTHY_LOGS = List.of("Validating Authorization header",
            "o.s.a.browser.BrowserTools : takeScreenshot: https://aws.amazon.com/bedrock/",
            "Browser session started: aws.browser.v1 -> 01JABCDEF");

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every runtime the runner invoked, so the tests can see which agent it reached for. */
    private final List<String> invoked = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    private RuntimeInvoker respondingInvoker() {
        return new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String query) {
                invoked.add(runtimeArn);
                return new Invocation("https://bedrock-agentcore.%s.amazonaws.com/runtimes/x".formatted(region), 200,
                        "{\"response\":\"PAGE: https://aws.amazon.com/bedrock/\",\"screenshots\":[]}");
            }
        };
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private BrowserVerificationRunner check(String json, RuntimeLogs logs) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-browser", "--test-config=" + configFile);
        var runner = new BrowserVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new SubAgentValidator(respondingInvoker(), new SubAgentReporter(frame)), frame,
                (region, profile, clientId, user) -> "a-token", (region, profile) -> logs, Duration.ZERO);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    private static RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> messages;
    }

    @Test
    void doesNothingWithoutTheVerifyBrowserFlag() {
        var args = List.of("--verify-troubleshooting");
        var runner = new BrowserVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new SubAgentValidator(respondingInvoker(), new SubAgentReporter(frame)), frame,
                (region, profile, clientId, user) -> "a-token", (region, profile) -> logging(HEALTHY_LOGS),
                Duration.ZERO);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(invoked).isEmpty();
    }

    @Test
    void passesAWorkingAgent() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Browser Agent")
            .contains("Checking the Browser agent...")
            .contains("Test 1: Browser Runtime Invocation")
            .contains("PASSED: Browser agent is working");
    }

    @Test
    void invokesTheBrowserRuntimeTheConfigurationNames() throws IOException {
        check(COMPLETE_CONFIG, logging(HEALTHY_LOGS));

        assertThat(invoked).containsOnly("arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/browser-abc");
    }

    @Test
    void asksForAScreenshotOfARealAddress() {
        assertThat(ExpectedSubAgent.BROWSER.invocationQuery())
            .isEqualTo("Take a screenshot of https://aws.amazon.com/bedrock/agentcore/");
        assertThat(ExpectedSubAgent.BROWSER.toolQuery())
            .isEqualTo("Open https://aws.amazon.com/bedrock/ and show me what the page looks like");
    }

    /** A browser session has to start and a page load before anything is logged. */
    @Test
    void waitsLongerForLogsThanTheGatewayBackedAgents() {
        assertThat(ExpectedSubAgent.BROWSER.logPropagationPause()).isEqualTo(Duration.ofSeconds(20));
    }

    /**
     * The pattern that is this agent's own. Neither "invoke" nor "call" appears in a browser
     * tool line, and the "tool" the check looks for comes from the logger name rather than the
     * message, so only pairing those two passes it.
     */
    @Test
    void countsAScreenshotAsAToolBeingUsed() throws IOException {
        var screenshotOnly = logging(List.of("o.s.a.browser.BrowserTools : takeScreenshot: https://example.com"));

        var runner = check(COMPLETE_CONFIG, screenshotOnly);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("✓ Tool invocation: true");
    }

    @Test
    void failsOnALeakItsOwnPatternsCatch() throws IOException {
        // Has to read as a tool line as well as a leak: the sensitive data check runs second,
        // and a line the tool check rejects fails on that instead and never reaches it.
        var leaky = logging(
                List.of("o.s.a.browser.BrowserTools : takeScreenshot with Authorization: Bearer eyJhbGciOi"));

        var runner = check(COMPLETE_CONFIG, leaky);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Sensitive data found in logs");
    }

    /**
     * Its leak patterns follow the product recommendation script's rather than the order
     * management one's, so a page or a log line mentioning a key is not a leak. A browser agent
     * reports on whatever a page said, which makes the bare "key" pattern far more likely to
     * fire on something harmless here than anywhere else.
     */
    @Test
    void doesNotTreatTheWordKeyAsALeak() throws IOException {
        var noisy = logging(List.of("o.s.a.browser.BrowserTools : takeScreenshot: https://example.com/api-key-guide"));

        var runner = check(COMPLETE_CONFIG, noisy);

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void failsWhenNothingInTheLogsShowsTheAgentWorking() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(List.of("Started", "Finished")));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - No evidence of tool/gateway usage in logs");
    }

    /**
     * The one difference in the harvested configuration: this runtime is optional there, so a
     * deployment that predates the browser agent harvests cleanly and only this check fails.
     */
    @Test
    void failsWhenTheConfigurationNamesNoBrowserRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Browser runtime ARN not found in configuration");
    }
}
