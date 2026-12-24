package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.CognitoDescriptions.AppClient;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.CognitoDescriptions.UserPool;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupRunner;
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

class CognitoVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "cognito_user_pool_id": "eu-west-1_abc123",
              "cognito_client_id": "client-1"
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
    private CognitoVerificationRunner runner(List<String> args, CognitoDescriptions descriptions) {
        var all = args.toArray(String[]::new);
        return new CognitoVerificationRunner(new DefaultApplicationArguments(all),
                new SetupConfigReader(new ObjectMapper()), new CognitoValidator(new CognitoReporter(frame)), frame,
                (region, profile) -> {
                    opened.add(region);
                    return descriptions;
                });
    }

    /** @return a reader answering as a healthy deployment would */
    private static CognitoDescriptions healthy() {
        return describing(Optional.of(new UserPool("customer-support-pool")),
                Optional.of(new AppClient("customer-support-client", List.of("ALLOW_ADMIN_USER_PASSWORD_AUTH"))));
    }

    private static CognitoDescriptions describing(Optional<UserPool> pool, Optional<AppClient> client) {
        return new CognitoDescriptions() {
            @Override
            public Optional<UserPool> describeUserPool(String userPoolId) {
                return pool;
            }

            @Override
            public Optional<AppClient> describeAppClient(String userPoolId, String clientId) {
                return client;
            }
        };
    }

    private Path writeConfig(String json) throws IOException {
        return Files.writeString(tempDir.resolve("test-config.json"), json);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private CognitoVerificationRunner check(String json, CognitoDescriptions descriptions) throws IOException {
        var args = List.of("--verify-cognito", "--test-config=" + writeConfig(json));
        var runner = runner(args, descriptions);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyCognitoFlag() {
        var runner = runner(List.of("--agent=order"), healthy());

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void doesNothingWhenTheSetupModeWasSelectedInstead() {
        var runner = runner(List.of("--setup"), healthy());

        runner.run("--setup");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAHealthyDeployment() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Cognito Configuration Validation")
            .contains("Region: eu-west-1")
            .contains("Checking Cognito configuration...")
            .contains("  User Pool: customer-support-pool")
            .contains("  App Client: customer-support-client")
            .contains("  Auth Flows: ALLOW_ADMIN_USER_PASSWORD_AUTH")
            .contains("PASSED: Cognito is properly configured");
    }

    @Test
    void checksTheRegionTheConfigurationRecords() throws IOException {
        check(COMPLETE_CONFIG, healthy());

        assertThat(opened).containsExactly("eu-west-1");
    }

    @Test
    void failsAndListsTheIssuesFound() throws IOException {
        var noPool = describing(Optional.empty(), Optional.empty());

        var runner = check(COMPLETE_CONFIG, noPool);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("FAILED: Cognito validation issues found")
            .contains("Issues:")
            .contains("  - User Pool not found: eu-west-1_abc123");
    }

    @Test
    void failsWhenTheConfigurationNamesNoAppClient() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_user_pool_id": "eu-west-1_abc123"}""", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - App Client ID not found in configuration");
    }

    @Test
    void reportsAMissingConfigurationRatherThanCheckingNothing() {
        var absent = tempDir.resolve("absent.json");
        var args = List.of("--verify-cognito", "--test-config=" + absent);
        var runner = runner(args, healthy());

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("Test: Cognito Configuration Validation")
            .contains("ERROR: Configuration file not found")
            .contains("--setup");
    }

    @Test
    void reportsAConfigurationThatNamesNoRegion() throws IOException {
        var runner = check("""
                {"cognito_user_pool_id": "eu-west-1_abc123", "cognito_client_id": "client-1"}""", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("ERROR: ").contains("does not name aws_region");
    }

    @Test
    void reportsAReaderThatCouldNotBeOpened() throws IOException {
        var args = List.of("--verify-cognito", "--test-config=" + writeConfig(COMPLETE_CONFIG));
        var failing = new CognitoVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new CognitoValidator(new CognitoReporter(frame)), frame,
                (region, profile) -> {
                    throw new IllegalStateException("no credentials for " + region);
                });

        failing.run(args.toArray(String[]::new));

        assertThat(failing.getExitCode()).isOne();
        assertThat(output()).contains("ERROR: no credentials for eu-west-1");
    }

    @Test
    void readsWhereTheSetupModeWritesByDefault() {
        // Not run: the default is the repository's own configuration, which a unit test must
        // not depend on. What matters is that the two modes name the same file.
        assertThat(SetupRunner.DEFAULT_OUTPUT).isEqualTo("scripts/test-config.json");
    }
}
