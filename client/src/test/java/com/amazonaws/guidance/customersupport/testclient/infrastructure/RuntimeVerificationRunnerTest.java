package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeVerificationRunnerTest {

    private static final String ARN_PREFIX = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/";

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "%1$ssupervisor-abc",
              "order_mgmt_runtime_arn": "%1$sorder-abc",
              "personalization_runtime_arn": "%1$spersonalization-abc",
              "product_recommendation_runtime_arn": "%1$sproduct-abc",
              "troubleshooting_runtime_arn": "%1$stroubleshooting-abc",
              "browser_runtime_arn": "%1$sbrowser-abc"
            }""".formatted(ARN_PREFIX);

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every region the runner opened a reader for, so the tests can see which one it used. */
    private final List<String> opened = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /**
     * @param args the command line, the config file's location aside
     * @param descriptions what the reader the runner opens will answer
     * @return a runner reading a temporary configuration rather than the repository's
     */
    private RuntimeVerificationRunner runner(List<String> args, RuntimeDescriptions descriptions) {
        return new RuntimeVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new RuntimeValidator(new RuntimeReporter(frame)), frame,
                (region, profile) -> {
                    opened.add(region);
                    return descriptions;
                });
    }

    /** @return a reader answering as a healthy deployment would */
    private static RuntimeDescriptions healthy() {
        return runtimeId -> Optional.of("READY");
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private RuntimeVerificationRunner check(String json, RuntimeDescriptions descriptions) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-runtimes", "--test-config=" + configFile);
        var runner = runner(args, descriptions);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyRuntimesFlag() {
        var runner = runner(List.of("--agent=order"), healthy());

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void doesNothingWhenAnotherModeWasSelectedInstead() {
        var runner = runner(List.of("--verify-memory"), healthy());

        runner.run("--verify-memory");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAHealthyDeployment() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: AgentCore Runtimes Validation")
            .contains("Region: eu-west-1")
            .contains("Checking AgentCore Runtimes...")
            .contains("  Supervisor: READY")
            .contains("  Troubleshooting: READY")
            .contains("  Browser: READY")
            .contains("PASSED: All runtimes are ready");
    }

    @Test
    void checksTheRegionTheConfigurationRecords() throws IOException {
        check(COMPLETE_CONFIG, healthy());

        assertThat(opened).containsExactly("eu-west-1");
    }

    @Test
    void looksRuntimesUpByTheIdAtTheEndOfTheConfiguredArn() throws IOException {
        var described = new ArrayList<String>();
        check(COMPLETE_CONFIG, runtimeId -> {
            described.add(runtimeId);
            return Optional.of("READY");
        });

        assertThat(described).containsExactly("supervisor-abc", "order-abc", "personalization-abc", "product-abc",
                "troubleshooting-abc", "browser-abc");
    }

    @Test
    void failsAndListsTheIssuesFound() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "supervisor_runtime_arn": "%ssupervisor-abc"}""".formatted(ARN_PREFIX),
                healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("FAILED: Runtime validation issues found")
            .contains("Issues:")
            .contains("  - Order Management runtime ARN not found in configuration")
            .contains("  - Troubleshooting runtime ARN not found in configuration")
            .contains("  - Browser runtime ARN not found in configuration");
    }

    @Test
    void reportsAMissingConfigurationRatherThanCheckingNothing() {
        var absent = tempDir.resolve("absent.json");
        var args = List.of("--verify-runtimes", "--test-config=" + absent);
        var runner = runner(args, healthy());

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("Test: AgentCore Runtimes Validation")
            .contains("ERROR: Configuration file not found")
            .contains("--setup");
    }

    @Test
    void reportsAConfigurationThatNamesNoRegion() throws IOException {
        var runner = check("""
                {"supervisor_runtime_arn": "%ssupervisor-abc"}""".formatted(ARN_PREFIX), healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("ERROR: ").contains("does not name aws_region");
    }

    @Test
    void reportsAReaderThatCouldNotBeOpened() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-runtimes", "--test-config=" + configFile);
        var failing = new RuntimeVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new RuntimeValidator(new RuntimeReporter(frame)), frame,
                (region, profile) -> {
                    throw new IllegalStateException("no credentials for " + region);
                });

        failing.run(args.toArray(String[]::new));

        assertThat(failing.getExitCode()).isOne();
        assertThat(output()).contains("ERROR: no credentials for eu-west-1");
    }
}
