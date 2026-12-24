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

class StackVerificationRunnerTest {

    /** All this check needs from the configuration is the region the stacks are deployed in. */
    private static final String COMPLETE_CONFIG = """
            {"aws_region": "eu-west-1"}""";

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
    private StackVerificationRunner runner(List<String> args, StackDescriptions descriptions) {
        return new StackVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new StackValidator(new StackReporter(frame)), frame,
                (region, profile) -> {
                    opened.add(region);
                    return descriptions;
                });
    }

    /** @return a reader answering as a fully deployed environment would */
    private static StackDescriptions healthy() {
        return stackName -> Optional.of("UPDATE_COMPLETE");
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private StackVerificationRunner check(String json, StackDescriptions descriptions) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-stacks", "--test-config=" + configFile);
        var runner = runner(args, descriptions);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyStacksFlag() {
        var runner = runner(List.of("--agent=order"), healthy());

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void doesNothingWhenAnotherModeWasSelectedInstead() {
        var runner = runner(List.of("--verify-runtimes"), healthy());

        runner.run("--verify-runtimes");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAFullyDeployedEnvironment() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: CloudFormation Stacks Validation")
            .contains("Region: eu-west-1")
            .contains("Checking CloudFormation stacks...")
            .contains("  CustomerSupportAssistantStack: UPDATE_COMPLETE")
            .contains("  KnowledgeBaseStack: UPDATE_COMPLETE")
            .contains("PASSED: All stacks are in successful status");
    }

    @Test
    void checksTheRegionTheConfigurationRecords() throws IOException {
        check(COMPLETE_CONFIG, healthy());

        assertThat(opened).containsExactly("eu-west-1");
    }

    @Test
    void failsAndListsTheIssuesFound() throws IOException {
        StackDescriptions missing = stackName -> "TroubleshootingAgentStack".equals(stackName) ? Optional.empty()
                : Optional.of("UPDATE_COMPLETE");

        var runner = check(COMPLETE_CONFIG, missing);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("FAILED: Stack validation issues found")
            .contains("Issues:")
            .contains("  - TroubleshootingAgentStack does not exist");
    }

    @Test
    void reportsAMissingConfigurationRatherThanCheckingNothing() {
        // The stack names are known without the configuration, but the region is not, and
        // checking the wrong region would be checking a different deployment.
        var absent = tempDir.resolve("absent.json");
        var args = List.of("--verify-stacks", "--test-config=" + absent);
        var runner = runner(args, healthy());

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("Test: CloudFormation Stacks Validation")
            .contains("ERROR: Configuration file not found")
            .contains("--setup");
    }

    @Test
    void reportsAConfigurationThatNamesNoRegion() throws IOException {
        var runner = check("{}", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("ERROR: ").contains("does not name aws_region");
    }

    @Test
    void reportsAReaderThatCouldNotBeOpened() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-stacks", "--test-config=" + configFile);
        var failing = new StackVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new StackValidator(new StackReporter(frame)), frame,
                (region, profile) -> {
                    throw new IllegalStateException("no credentials for " + region);
                });

        failing.run(args.toArray(String[]::new));

        assertThat(failing.getExitCode()).isOne();
        assertThat(output()).contains("ERROR: no credentials for eu-west-1");
    }
}
