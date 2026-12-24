package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.KnowledgeBaseDescriptions.KnowledgeBase;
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

class KnowledgeBaseVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "kb_id": "kb-personalization",
              "troubleshooting_kb_id": "kb-troubleshooting"
            }""";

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
    private KnowledgeBaseVerificationRunner runner(List<String> args, KnowledgeBaseDescriptions descriptions) {
        return new KnowledgeBaseVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new KnowledgeBaseValidator(new KnowledgeBaseReporter(frame)), frame, (region, profile) -> {
                    opened.add(region);
                    return descriptions;
                });
    }

    /** @return a reader answering as a healthy deployment would */
    private static KnowledgeBaseDescriptions healthy() {
        return id -> Optional.of(new KnowledgeBase(switch (id) {
            case "kb-personalization" -> "customer-preferences";
            case "kb-troubleshooting" -> "product-troubleshooting";
            default -> throw new AssertionError("unexpected knowledge base " + id);
        }, "ACTIVE"));
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private KnowledgeBaseVerificationRunner check(String json, KnowledgeBaseDescriptions descriptions)
            throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-knowledge-bases", "--test-config=" + configFile);
        var runner = runner(args, descriptions);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyKnowledgeBasesFlag() {
        var runner = runner(List.of("--agent=order"), healthy());

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void doesNothingWhenAnotherModeWasSelectedInstead() {
        var runner = runner(List.of("--verify-gateways"), healthy());

        runner.run("--verify-gateways");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAHealthyDeployment() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Knowledge Bases Validation")
            .contains("Region: eu-west-1")
            .contains("Checking Knowledge Bases...")
            .contains("  Personalization: customer-preferences - ACTIVE")
            .contains("  Troubleshooting: product-troubleshooting - ACTIVE")
            .contains("PASSED: All Knowledge Bases are active");
    }

    @Test
    void checksTheRegionTheConfigurationRecords() throws IOException {
        check(COMPLETE_CONFIG, healthy());

        assertThat(opened).containsExactly("eu-west-1");
    }

    @Test
    void failsAndListsTheIssuesFound() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "kb_id": "kb-personalization"}""", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("FAILED: Knowledge Base validation issues found")
            .contains("Issues:")
            .contains("  - Troubleshooting Knowledge Base ID not found in configuration");
    }

    @Test
    void reportsAMissingConfigurationRatherThanCheckingNothing() {
        var absent = tempDir.resolve("absent.json");
        var args = List.of("--verify-knowledge-bases", "--test-config=" + absent);
        var runner = runner(args, healthy());

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("Test: Knowledge Bases Validation")
            .contains("ERROR: Configuration file not found")
            .contains("--setup");
    }

    @Test
    void reportsAConfigurationThatNamesNoRegion() throws IOException {
        var runner = check("""
                {"kb_id": "kb-personalization"}""", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("ERROR: ").contains("does not name aws_region");
    }

    @Test
    void reportsAReaderThatCouldNotBeOpened() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-knowledge-bases", "--test-config=" + configFile);
        var failing = new KnowledgeBaseVerificationRunner(
                new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()),
                new KnowledgeBaseValidator(new KnowledgeBaseReporter(frame)), frame, (region, profile) -> {
                    throw new IllegalStateException("no credentials for " + region);
                });

        failing.run(args.toArray(String[]::new));

        assertThat(failing.getExitCode()).isOne();
        assertThat(output()).contains("ERROR: no credentials for eu-west-1");
    }
}
