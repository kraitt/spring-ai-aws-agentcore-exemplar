package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader;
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
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SetupRunnerTest {

    private static final String USERS = "--config=classpath:fixtures/test_users_config-full.json";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final SetupReporter reporter = new SetupReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    @TempDir
    private Path tempDir;

    private SetupRunner runner(ApplicationArguments arguments) {
        return new SetupRunner(arguments, new StackOutputCollector(reporter),
                new TestConfigLoader(objectMapper, new DefaultResourceLoader()), new SetupConfigWriter(objectMapper),
                reporter);
    }

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return a source answering with every output the deployed stacks would declare */
    private static StackOutputSource completeDeployment() {
        var byStack = new HashMap<String, Map<String, String>>();
        for (StackOutput output : StackOutput.values()) {
            byStack.computeIfAbsent(output.stackName(), name -> new HashMap<>())
                .put(output.outputKey(), "value-for-" + output.configKey());
        }
        return stackName -> byStack.getOrDefault(stackName, Map.of());
    }

    @Test
    void doesNothingWithoutTheSetupFlag() {
        var runner = runner(new DefaultApplicationArguments("--agent=order"));

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void writesTheConfigurationACompleteDeploymentYields() throws IOException {
        var destination = tempDir.resolve("test-config.json");

        var exitCode = runner(new DefaultApplicationArguments("--setup", USERS)).setUp(completeDeployment(),
                "eu-west-1", destination);

        assertThat(exitCode).isZero();
        var parsed = objectMapper.readTree(Files.readString(destination));
        assertThat(parsed.path("aws_region").asText()).isEqualTo("eu-west-1");
        assertThat(parsed.path("supervisor_runtime_arn").asText()).isEqualTo("value-for-supervisor_runtime_arn");
        assertThat(parsed.path("test_user").path("username").asText()).isEqualTo("a@example.com");
        assertThat(output()).contains("✓ Using test user: a@example.com (customer_id: c001)")
            .contains("Configuration Summary")
            .contains("✓ Setup completed successfully!");
    }

    @Test
    void failsWithoutWritingWhenAStackIsMissing() {
        var destination = tempDir.resolve("test-config.json");
        StackOutputSource incomplete = stackName -> "TroubleshootingAgentStack".equals(stackName) ? Map.of()
                : completeDeployment().outputsFor(stackName);

        var exitCode = runner(new DefaultApplicationArguments("--setup", USERS)).setUp(incomplete, "eu-west-1",
                destination);

        assertThat(exitCode).isOne();
        assertThat(destination).doesNotExist();
        assertThat(output()).contains("⚠ Configuration Incomplete!")
            .contains("• troubleshooting_runtime_arn")
            .contains("• troubleshooting_gateway_id");
    }

    @Test
    void skipsTheTestUserLookupWithoutAUserPool() {
        StackOutputSource noCognito = stackName -> "CustomerSupportAssistantStack".equals(stackName) ? Map.of()
                : completeDeployment().outputsFor(stackName);

        var exitCode = runner(new DefaultApplicationArguments("--setup", USERS)).setUp(noCognito, "eu-west-1",
                tempDir.resolve("test-config.json"));

        assertThat(exitCode).isOne();
        assertThat(output()).contains("⚠ Warning: Cognito User Pool ID not found, skipping test user setup")
            .contains("• test_user");
    }

    @Test
    void reportsAMissingTestUsersFileAndFailsValidation() {
        var exitCode = runner(new DefaultApplicationArguments("--setup", "--config=classpath:fixtures/absent.json"))
            .setUp(completeDeployment(), "eu-west-1", tempDir.resolve("test-config.json"));

        assertThat(exitCode).isOne();
        assertThat(output()).contains("⚠ Error: Could not load test users config").contains("• test_user");
    }

    @Test
    void defaultsToTheTestUsersFileNamedAfterTheRegion() {
        runner(new DefaultApplicationArguments("--setup")).setUp(completeDeployment(), "eu-west-1",
                tempDir.resolve("test-config.json"));

        assertThat(output()).contains(
                "Using existing test users from " + TestConfigLoader.defaultConfigLocation("eu-west-1"))
            .contains("test-users-config-eu-west-1.json");
    }

    @Test
    void writesWhereTheChecksLookByDefault() {
        assertThat(SetupRunner.DEFAULT_OUTPUT).isEqualTo("scripts/test-config.json");
    }
}
