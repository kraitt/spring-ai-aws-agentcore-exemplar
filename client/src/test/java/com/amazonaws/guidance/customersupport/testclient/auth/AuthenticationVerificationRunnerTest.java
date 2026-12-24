package com.amazonaws.guidance.customersupport.testclient.auth;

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

import static org.assertj.core.api.Assertions.assertThat;

class AuthenticationVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "cognito_user_pool_id": "eu-west-1_abc123",
              "cognito_client_id": "client-1",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every call the runner made against the pool, so the tests can see what it did to it. */
    private final List<String> calls = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /**
     * @param existing whether the pool already holds the user
     * @param challenge whether signing in raises the first-login challenge
     * @return an administrator that records what it was asked and needs no credentials
     */
    private CognitoAdministration pool(boolean existing, boolean challenge) {
        return new CognitoAdministration() {
            @Override
            public TestUser createTestUser(String userPoolId, String username, String temporaryPassword) {
                calls.add("create %s in %s with %s".formatted(username, userPoolId, temporaryPassword));
                return existing ? TestUser.ALREADY_EXISTED : TestUser.CREATED;
            }

            @Override
            public SignIn signIn(String userPoolId, String clientId, String username, String password) {
                calls.add("signIn %s in %s via %s".formatted(username, userPoolId, clientId));
                return new SignIn("an-access-token-of-some-length", challenge);
            }
        };
    }

    private CognitoAdministration refusing(String message) {
        return new CognitoAdministration() {
            @Override
            public TestUser createTestUser(String userPoolId, String username, String temporaryPassword) {
                calls.add("create " + username);
                return TestUser.CREATED;
            }

            @Override
            public SignIn signIn(String userPoolId, String clientId, String username, String password) {
                throw new AuthenticationException(message);
            }
        };
    }

    private AuthenticationVerificationRunner runner(List<String> args, CognitoAdministration administration) {
        return new AuthenticationVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), frame, new AuthenticationReporter(frame),
                (region, profile) -> administration);
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private AuthenticationVerificationRunner check(String json, CognitoAdministration administration,
            String... extraArgs) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = new ArrayList<>(List.of("--verify-authentication", "--test-config=" + configFile));
        args.addAll(List.of(extraArgs));
        var runner = runner(args, administration);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyAuthenticationFlag() {
        var args = List.of("--verify-supervisor-basic");
        var runner = runner(args, pool(false, false));

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(calls).isEmpty();
    }

    @Test
    void passesACustomerThatCanSignIn() throws IOException {
        var runner = check(COMPLETE_CONFIG, pool(true, false));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Authentication")
            .contains("Checking the test customer can sign in...")
            .contains("Step 2: Sign In")
            .contains("  Auth flow: ADMIN_NO_SRP_AUTH")
            .contains("✓ Access token obtained (30 characters)")
            .contains("PASSED: the test customer can sign in");
    }

    @Test
    void leavesThePoolAloneUnlessAskedToCreateTheUser() throws IOException {
        // Every other --verify-* flag only reads, and this one keeps to that by default.
        check(COMPLETE_CONFIG, pool(false, false));

        assertThat(calls).noneMatch(call -> call.startsWith("create"));
        assertThat(output()).contains("  Skipping user creation (pass --create-test-user to create it)");
    }

    @Test
    void createsTheUserWhenAskedTo() throws IOException {
        var runner = check(COMPLETE_CONFIG, pool(false, false), "--create-test-user");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("✓ Created test user: a@example.com");
        // The configured password doubles as the temporary one, which is what lets the
        // challenge below promote it rather than leaving the user locked out.
        assertThat(calls).first().asString().isEqualTo("create a@example.com in eu-west-1_abc123 with pw");
    }

    @Test
    void treatsAnExistingUserAsSuccess() throws IOException {
        var runner = check(COMPLETE_CONFIG, pool(true, false), "--create-test-user");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("✓ Test user already exists: a@example.com");
    }

    @Test
    void saysWhenAnsweringTheChallengeMadeThePasswordPermanent() throws IOException {
        // The first sign-in for a user created with a temporary password, which changes the
        // pool -- worth saying out loud rather than leaving in the exit code.
        var runner = check(COMPLETE_CONFIG, pool(false, true), "--create-test-user");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("✓ Answered NEW_PASSWORD_REQUIRED (the password is now permanent)");
    }

    @Test
    void doesNotSaySoWhenNoChallengeWasRaised() throws IOException {
        check(COMPLETE_CONFIG, pool(true, false));

        assertThat(output()).doesNotContain("NEW_PASSWORD_REQUIRED");
    }

    @Test
    void neverPrintsTheTokenItself() throws IOException {
        // It is a bearer credential and this output goes to a terminal and a log.
        check(COMPLETE_CONFIG, pool(true, false));

        assertThat(output()).doesNotContain("an-access-token-of-some-length");
    }

    @Test
    void signsInAgainstThePoolAndClientTheConfigurationNames() throws IOException {
        check(COMPLETE_CONFIG, pool(true, false));

        assertThat(calls).containsExactly("signIn a@example.com in eu-west-1_abc123 via client-1");
    }

    @Test
    void failsWhenThePoolRejectsTheLogin() throws IOException {
        var runner = check(COMPLETE_CONFIG, refusing("Authentication failed for a@example.com: Incorrect username or password."));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output())
            .contains("  - Authentication failed for a@example.com: Incorrect username or password.");
    }

    @Test
    void failsWhenTheConfigurationNamesNoUserPool() throws IOException {
        // The pool id is what separates this check from every other one: they authenticate
        // through the app client alone and never need it.
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_client_id": "client-1",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                pool(true, false));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - User Pool ID not found in configuration");
        assertThat(calls).isEmpty();
    }

    @Test
    void failsWhenTheConfigurationNamesNoAppClient() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_user_pool_id": "eu-west-1_abc123",
                 "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}}""",
                pool(true, false));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - App Client ID not found in configuration");
        assertThat(calls).isEmpty();
    }

    @Test
    void failsWhenTheConfigurationNamesNoTestUser() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "cognito_user_pool_id": "eu-west-1_abc123",
                 "cognito_client_id": "client-1"}""", pool(true, false));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("  - Test user not found in configuration");
        assertThat(calls).isEmpty();
    }
}
