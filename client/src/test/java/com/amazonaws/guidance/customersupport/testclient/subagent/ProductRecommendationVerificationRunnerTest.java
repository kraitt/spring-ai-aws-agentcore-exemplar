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

class ProductRecommendationVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "product_recommendation_runtime_arn":
                  "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/product-abc",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    private static final List<String> HEALTHY_LOGS = List.of("Validating Authorization header",
            "Invoked tool product_recommendation_get_organic", "POST to gateway for sponsored products");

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
                        "{\"response\":\"a laptop and a sponsored monitor\"}");
            }
        };
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private ProductRecommendationVerificationRunner check(String json, RuntimeLogs logs) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-product-recommendation", "--test-config=" + configFile);
        var runner = new ProductRecommendationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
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
    void doesNothingWithoutTheVerifyProductRecommendationFlag() {
        var args = List.of("--verify-personalization");
        var runner = new ProductRecommendationVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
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
        assertThat(output()).contains("Test: Product Recommendation Agent")
            .contains("Checking the Product Recommendation agent...")
            .contains("Test 1: Product Recommendation Runtime Invocation")
            .contains("Test 2: Product Recommendation Gateway Tool Usage")
            .contains("✓ No sensitive data: true")
            .contains("PASSED: Product Recommendation agent is working");
    }

    @Test
    void doesNotMeasureTheAnswer() {
        // Its script, unlike the personalization one, never looks at the length.
        assertThat(ExpectedSubAgent.PRODUCT_RECOMMENDATION.minimumResponseLength()).isZero();
    }

    @Test
    void invokesTheProductRuntimeTheConfigurationNames() throws IOException {
        check(COMPLETE_CONFIG, logging(HEALTHY_LOGS));

        assertThat(invoked).containsOnly("arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/product-abc");
    }

    @Test
    void asksTheQueriesItsOwnScriptAsks() {
        assertThat(ExpectedSubAgent.PRODUCT_RECOMMENDATION.invocationQuery())
            .isEqualTo("What products do you recommend for me?");
        assertThat(ExpectedSubAgent.PRODUCT_RECOMMENDATION.toolQuery())
            .isEqualTo("Show me organic and sponsored product recommendations");
    }

    @Test
    void waitsTwiceAsLongAsTheOtherAgentsForLogs() {
        assertThat(ExpectedSubAgent.PRODUCT_RECOMMENDATION.logPropagationPause()).isEqualTo(Duration.ofSeconds(20));
        assertThat(ExpectedSubAgent.ORDER_MANAGEMENT.logPropagationPause()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void failsOnALeakItsOwnPatternsCatch() throws IOException {
        var leaky = logging(List.of("Invoked tool with header Authorization: Bearer eyJhbGciOi"));

        var runner = check(COMPLETE_CONFIG, leaky);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Sensitive data found in logs");
    }

    @Test
    void passesLogsThatOnlyTheOrderManagementPatternsWouldFlag() throws IOException {
        // Its list has no bare "key", so an idempotency key in the logs is not a leak here.
        var noisy = logging(List.of("Invoked tool with idempotency key abc-123"));

        var runner = check(COMPLETE_CONFIG, noisy);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("✓ No sensitive data: true");
    }

    @Test
    void failsWhenNothingInTheLogsShowsTheAgentWorking() throws IOException {
        var runner = check(COMPLETE_CONFIG, logging(List.of("Started", "Finished")));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - No evidence of tool/gateway usage in logs");
    }

    @Test
    void failsWhenTheConfigurationNamesNoProductRuntime() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                logging(HEALTHY_LOGS));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Product Recommendation runtime ARN not found in configuration");
    }
}
