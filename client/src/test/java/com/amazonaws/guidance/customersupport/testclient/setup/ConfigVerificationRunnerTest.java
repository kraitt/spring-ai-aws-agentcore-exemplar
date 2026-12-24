package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigVerificationRunnerTest {

    /** Everything validate_config asks for, so the check has nothing to report. */
    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-abc",
              "order_mgmt_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/order-abc",
              "personalization_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/personalization-abc",
              "product_recommendation_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/product-abc",
              "troubleshooting_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/troubleshooting-abc",
              "order_mgmt_gateway_id": "gw-order",
              "personalization_gateway_id": "gw-personalization",
              "troubleshooting_gateway_id": "gw-troubleshooting",
              "cognito_user_pool_id": "eu-west-1_abc123",
              "cognito_client_id": "client-1",
              "memory_id": "mem-1",
              "kb_id": "KB123",
              "troubleshooting_kb_id": "KB456",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    private ConfigVerificationRunner runner(List<String> args) {
        return new ConfigVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), frame);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private ConfigVerificationRunner check(String json) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-config", "--test-config=" + configFile);
        var runner = runner(args);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyConfigFlag() {
        var args = List.of("--verify-stacks");
        var runner = runner(args);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesACompleteConfiguration() throws IOException {
        var runner = check(COMPLETE_CONFIG);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Configuration")
            .contains("Region: eu-west-1")
            .contains("PASSED: configuration has every required field");
    }

    @Test
    void talksToNothing() throws IOException {
        // No region argument, no credentials, no AWS client: the point of this mode is that
        // it can answer before any of that is available.
        var runner = check(COMPLETE_CONFIG);

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void namesEveryMissingRequiredField() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""");

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - supervisor_runtime_arn")
            .contains("  - order_mgmt_runtime_arn")
            .contains("  - troubleshooting_kb_id")
            .contains("  - memory_id")
            .contains("  - cognito_user_pool_id");
    }

    @Test
    void doesNotRequireTheTwoProductGateways() throws IOException {
        // validate_config asks for the order, personalization and troubleshooting gateways and
        // not the sponsored and organic product ones, which the stack may legitimately omit.
        var runner = check(COMPLETE_CONFIG);

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).doesNotContain("product_recommendation_sponsored_gateway_id")
            .doesNotContain("product_recommendation_organic_gateway_id");
    }

    @Test
    void reportsAMissingRegionAsAFieldRatherThanAnAbortedRun() throws IOException {
        // Every other mode stops dead without a region, having nowhere to look; this one has
        // nowhere to look either and reports it as the missing field it is.
        var runner = check(COMPLETE_CONFIG.replace("\"aws_region\": \"eu-west-1\",", ""));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("Region: (not set)").contains("  - aws_region");
    }

    @Test
    void namesTheNestedTestUserFieldsItIsShort() throws IOException {
        var runner = check(COMPLETE_CONFIG.replace(
                "\"test_user\": {\"username\": \"a@example.com\", \"password\": \"pw\", \"customer_id\": \"cust001\"}",
                "\"test_user\": {\"username\": \"a@example.com\"}"));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - test_user.password").contains("  - test_user.customer_id");
    }

    @Test
    void reportsAnAbsentTestUserAsOneFieldRatherThanThree() throws IOException {
        // As validate_config does: no test_user at all is a single finding, and it does not go
        // on to fault the three fields inside the object that is not there.
        var runner = check(COMPLETE_CONFIG.replaceAll(
                ",\\s*\"test_user\": \\{[^}]*}", ""));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - test_user").doesNotContain("  - test_user.password");
    }

    @Test
    void treatsABlankFieldAsAMissingOne() throws IOException {
        var runner = check(COMPLETE_CONFIG.replace("\"memory_id\": \"mem-1\"", "\"memory_id\": \"\""));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - memory_id");
    }

    @Test
    void countsWhatItFoundMissing() throws IOException {
        var runner = check(COMPLETE_CONFIG.replace("\"memory_id\": \"mem-1\"", "\"memory_id\": \"\""));

        assertThat(output()).contains("FAILED: configuration is missing 1 required field")
            .doesNotContain("1 required fields");
    }

    @Test
    void saysWhereItLookedWhenThereIsNoConfigurationAtAll() {
        var args = List.of("--verify-config", "--test-config=" + tempDir.resolve("absent.json"));
        var runner = runner(args);

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("Configuration file not found. Looked in:")
            .contains("absent.json")
            .contains("--setup");
    }

    @Test
    void reportsAFileThatIsNotJson() throws IOException {
        var runner = check("not json at all");

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("ERROR:");
    }
}
