package com.amazonaws.guidance.customersupport.testclient.users;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.config.ConfigNotFoundException;
import com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutputSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestUsersSetupRunnerTest {

    private static final String PASSWORD = "--password=TestPassword123!";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final TestUsersReporter reporter = new TestUsersReporter(
            new PrintStream(console, true, StandardCharsets.UTF_8));

    private final RecordingAdministration administration = new RecordingAdministration();

    @TempDir
    private Path tempDir;

    private TestUsersSetupRunner runner(ApplicationArguments arguments) {
        return new TestUsersSetupRunner(arguments, new TestConfigLoader(objectMapper, new DefaultResourceLoader()),
                new TestUsersConfigWriter(objectMapper), reporter, (region, profile) -> administration);
    }

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return a source answering with the three outputs this mode needs */
    private static StackOutputSource deployedStack() {
        return stackName -> StackOutput.COGNITO_USER_POOL.stackName().equals(stackName)
                ? Map.of(StackOutput.COGNITO_USER_POOL.outputKey(), "eu-west-1_abc123",
                        StackOutput.COGNITO_CLIENT.outputKey(), "client-abc", StackOutput.SUPERVISOR_RUNTIME.outputKey(),
                        "arn:aws:bedrock-agentcore:eu-west-1:111122223333:runtime/supervisor-xyz")
                : Map.of();
    }

    /** Stands in for the deployed pool, recording what it was asked to do. */
    private static final class RecordingAdministration implements CustomerAdministration {

        private final List<TestCustomer> upserted = new ArrayList<>();

        private String refuses;

        private boolean closed;

        @Override
        public Outcome upsert(String userPoolId, TestCustomer customer, String password) {
            if (customer.email().equals(refuses)) {
                throw new AuthenticationException(
                        "Failed to create/update user %s: Password does not conform to policy".formatted(refuses));
            }
            upserted.add(customer);
            return Outcome.CREATED;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    void doesNothingWithoutTheFlag() {
        var runner = runner(new DefaultApplicationArguments("--agent=order"));

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
        assertThat(administration.upserted).isEmpty();
    }

    @Test
    void refusesToRunWithoutAPassword() {
        var runner = runner(new DefaultApplicationArguments("--setup-test-users"));

        runner.run("--setup-test-users");

        // Checked before any AWS call: creating half the roster and only then finding out
        // would leave a pool nobody has the password for.
        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("--password is required unless --config-only is given");
        assertThat(administration.upserted).isEmpty();
    }

    @Test
    void createsTheWholeRosterAndWritesTheirCredentials() throws IOException {
        var destination = tempDir.resolve("test-users-config-eu-west-1.json");

        var exitCode = runner(new DefaultApplicationArguments("--setup-test-users", PASSWORD)).setUp(deployedStack(),
                "eu-west-1", "sandbox", destination);

        assertThat(exitCode).isZero();
        assertThat(administration.upserted).isEqualTo(TestCustomer.roster());
        assertThat(administration.closed).isTrue();

        var parsed = objectMapper.readTree(Files.readString(destination));
        assertThat(parsed.path("region").asText()).isEqualTo("eu-west-1");
        assertThat(parsed.path("profile").asText()).isEqualTo("sandbox");
        assertThat(parsed.path("user_pool_id").asText()).isEqualTo("eu-west-1_abc123");
        assertThat(parsed.path("client_id").asText()).isEqualTo("client-abc");
        assertThat(parsed.path("runtime_arn").asText())
            .isEqualTo("arn:aws:bedrock-agentcore:eu-west-1:111122223333:runtime/supervisor-xyz");
        assertThat(parsed.path("users")).hasSize(TestCustomer.roster().size());
        assertThat(parsed.path("users").get(0).path("email").asText()).isEqualTo("mateo_jackson@example.com");
        assertThat(parsed.path("users").get(0).path("customer_id").asText()).isEqualTo("cust001");
        assertThat(parsed.path("users").get(0).path("password").asText()).isEqualTo("TestPassword123!");
        assertThat(output()).contains("👤 Creating user: mateo_jackson@example.com (customer_id: cust001)")
            .contains("✅ Setup complete: 10/10 users ready");
    }

    @Test
    void recordsTheDefaultProfileWhenNoneWasNamed() throws IOException {
        var destination = tempDir.resolve("test-users-config-eu-west-1.json");

        runner(new DefaultApplicationArguments("--setup-test-users", PASSWORD)).setUp(deployedStack(), "eu-west-1",
                null, destination);

        assertThat(objectMapper.readTree(Files.readString(destination)).path("profile").asText()).isEqualTo("default");
    }

    @Test
    void failsWithoutWritingOrTouchingThePoolWhenAnOutputIsMissing() {
        var destination = tempDir.resolve("test-users-config-eu-west-1.json");
        StackOutputSource noClient = stackName -> Map.of(StackOutput.COGNITO_USER_POOL.outputKey(), "eu-west-1_abc123");

        var exitCode = runner(new DefaultApplicationArguments("--setup-test-users", PASSWORD)).setUp(noClient,
                "eu-west-1", null, destination);

        // A file naming a pool that is not there is worse than no file: the mode that reads it
        // next would fail somewhere that says nothing about why.
        assertThat(exitCode).isOne();
        assertThat(destination).doesNotExist();
        assertThat(administration.upserted).isEmpty();
        assertThat(output()).contains("❌ Missing required CDK outputs")
            .contains("• UserPoolClientId")
            .contains("• SupervisorAgentRuntimeArn");
    }

    @Test
    void createsTheRestWhenThePoolRefusesOne() throws IOException {
        administration.refuses = "jane_doe@example.com";
        var destination = tempDir.resolve("test-users-config-eu-west-1.json");

        var exitCode = runner(new DefaultApplicationArguments("--setup-test-users", PASSWORD)).setUp(deployedStack(),
                "eu-west-1", null, destination);

        // One rejected customer does not decide the fate of the other nine -- but the run
        // still exits non-zero, since a half-seeded pool is not success.
        assertThat(exitCode).isOne();
        assertThat(administration.upserted).hasSize(TestCustomer.roster().size() - 1);
        assertThat(output()).contains("❌ Failed to create/update user").contains("⚠ Setup complete: 9/10 users ready");
        // The file still lists everyone: it describes the roster the deployment is meant to
        // hold, and the count above is what says how much of it it does.
        assertThat(objectMapper.readTree(Files.readString(destination)).path("users"))
            .hasSize(TestCustomer.roster().size());
    }

    @Test
    void configOnlyRefreshesTheOutputsAndLeavesThePoolAlone() throws IOException {
        var destination = tempDir.resolve("test-users-config-eu-west-1.json");
        Files.writeString(destination, """
                {
                  "region": "eu-west-1",
                  "profile": "default",
                  "user_pool_id": "eu-west-1_stale",
                  "client_id": "client-stale",
                  "runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:111122223333:runtime/supervisor-stale",
                  "users": [
                    {"email": "a@example.com", "customer_id": "c001", "password": "pw1"},
                    {"email": "b@example.com", "customer_id": "c002", "password": "pw2"}
                  ]
                }""");

        var exitCode = runner(new DefaultApplicationArguments("--setup-test-users", "--config-only"))
            .setUp(deployedStack(), "eu-west-1", null, destination);

        assertThat(exitCode).isZero();
        assertThat(administration.upserted).isEmpty();
        var parsed = objectMapper.readTree(Files.readString(destination));
        assertThat(parsed.path("runtime_arn").asText()).endsWith("supervisor-xyz");
        // Each user keeps their own password rather than being rewritten with the first
        // user's, which stays correct if the roster ever holds differing passwords.
        assertThat(parsed.path("users").get(1).path("password").asText()).isEqualTo("pw2");
        assertThat(output()).contains("Keeping the 2 users already in");
    }

    @Test
    void configOnlyFailsWhenThereIsNoFileToKeepUsersFrom() {
        var destination = tempDir.resolve("test-users-config-eu-west-1.json");
        var runner = runner(new DefaultApplicationArguments("--setup-test-users", "--config-only"));

        // Raised rather than reported here; run() is what turns it into a printed failure and
        // a non-zero exit, along with everything else that can go wrong against AWS.
        assertThatThrownBy(() -> runner.setUp(deployedStack(), "eu-west-1", null, destination))
            .isInstanceOf(ConfigNotFoundException.class);
        assertThat(destination).doesNotExist();
        assertThat(administration.upserted).isEmpty();
    }

    @Test
    void writesWhereTheOtherModesReadTheCredentialsFrom() {
        // The one copy every other mode loads is this file, so writing here is what publishes
        // it; no rebuild is involved.
        assertThat(TestUsersSetupRunner.DEFAULT_OUTPUT.formatted("eu-west-1"))
            .isEqualTo("scripts/test-users-config-eu-west-1.json");
    }
}
