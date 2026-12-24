package com.amazonaws.guidance.customersupport.testclient.describe;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.GatewayDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.KnowledgeBaseDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.RuntimeDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.StackDescriptions;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ResourceDescriptionRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "supervisor_runtime_arn": "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-abc",
              "order_mgmt_gateway_id": "gw-order",
              "kb_id": "KB123",
              "test_user": {"username": "a@example.com", "password": "pw", "customer_id": "cust001"}
            }""";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    private static StackDescriptions stacks(String status) {
        return stackName -> Optional.ofNullable(status);
    }

    private static ResourceDescriptionRunner.StackOutputsFactory.CloseableStackOutputs outputs(
            Map<String, String> byStack) {
        return stackName -> byStack;
    }

    private static RuntimeDescriptions runtimes(String status) {
        return runtimeId -> Optional.ofNullable(status);
    }

    private static GatewayDescriptions gateways(String status, List<String> targets) {
        return new GatewayDescriptions() {
            @Override
            public Optional<String> describeStatus(String gatewayId) {
                return Optional.ofNullable(status);
            }

            @Override
            public Optional<List<String>> listTargetNames(String gatewayId) {
                return Optional.ofNullable(targets);
            }
        };
    }

    private static KnowledgeBaseDescriptions knowledgeBases(String status) {
        return id -> status == null ? Optional.empty()
                : Optional.of(new KnowledgeBaseDescriptions.KnowledgeBase("support-kb", status));
    }

    private ResourceDescriptionRunner runner(List<String> args, StackDescriptions stackDescriptions,
            Map<String, String> stackOutputs, RuntimeDescriptions runtimeDescriptions,
            GatewayDescriptions gatewayDescriptions, KnowledgeBaseDescriptions knowledgeBaseDescriptions) {
        return new ResourceDescriptionRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new ResourceDescriber(
                        new ResourceDescriptionReporter(frame)),
                frame, (region, profile) -> stackDescriptions, (region, profile) -> outputs(stackOutputs),
                (region, profile) -> runtimeDescriptions, (region, profile) -> gatewayDescriptions,
                (region, profile) -> knowledgeBaseDescriptions);
    }

    /** Runs the mode against a configuration file holding the given JSON. */
    private ResourceDescriptionRunner describe(String json, Map<String, String> stackOutputs) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--describe-resources", "--test-config=" + configFile);
        var runner = runner(args, stacks("CREATE_COMPLETE"), stackOutputs, runtimes("READY"),
                gateways("READY", List.of("order-target")), knowledgeBases("ACTIVE"));
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    private static Map<String, String> someOutputs() {
        var outputs = new LinkedHashMap<String, String>();
        outputs.put("SupervisorAgentRuntimeArn", "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-abc");
        return outputs;
    }

    @Test
    void doesNothingWithoutTheDescribeResourcesFlag() {
        var args = List.of("--verify-stacks");
        var runner = runner(args, stacks("CREATE_COMPLETE"), someOutputs(), runtimes("READY"),
                gateways("READY", List.of()), knowledgeBases("ACTIVE"));

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void printsEveryGroupOfResources() throws IOException {
        var runner = describe(COMPLETE_CONFIG, someOutputs());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Describe: Deployed Resources")
            .contains("CloudFormation Stacks")
            .contains("AgentCore Runtimes")
            .contains("AgentCore Gateways")
            .contains("Knowledge Bases")
            .contains("Described every resource the configuration names");
    }

    @Test
    void printsStatusesWithoutJudgingThem() throws IOException {
        // A status no check would accept is printed the same way as a healthy one: this mode
        // reports what AWS said and rules on none of it.
        var args = List.of("--describe-resources",
                "--test-config=" + Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG));
        var runner = runner(args, stacks("ROLLBACK_COMPLETE"), someOutputs(), runtimes("CREATE_FAILED"),
                gateways("FAILED", List.of()), knowledgeBases("DELETING"));

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("ROLLBACK_COMPLETE")
            .contains("CREATE_FAILED")
            .contains("FAILED")
            .contains("DELETING");
    }

    @Test
    void marksOutputsTheSetupStepDoesNotHarvest() throws IOException {
        // The reason to print outputs at all: an output published under a name this harness
        // does not know looks identical to a missing one from inside --setup.
        var outputs = new LinkedHashMap<String, String>();
        outputs.put("SupervisorAgentRuntimeArn", "arn:aws:...:runtime/supervisor-abc");
        outputs.put("SomethingTheHarnessIgnores", "a-value");

        describe(COMPLETE_CONFIG, outputs);

        assertThat(output()).contains("  SupervisorAgentRuntimeArn = arn:aws:...:runtime/supervisor-abc")
            .contains("  SomethingTheHarnessIgnores * = a-value")
            .contains("* output is published by the stack but not harvested by --setup");
    }

    @Test
    void looksRuntimesUpByIdRatherThanByArn() throws IOException {
        // GetAgentRuntime takes an agentRuntimeId, and has no parameter that accepts the ARN
        // the configuration records.
        describe(COMPLETE_CONFIG, someOutputs());

        assertThat(output()).contains("Supervisor (supervisor-abc): READY");
    }

    @Test
    void listsGatewayTargetsSeparately() throws IOException {
        // GetGateway carries no targets, so they come from ListGatewayTargets: reading them
        // off the get-gateway response would always find none.
        describe(COMPLETE_CONFIG, someOutputs());

        assertThat(output()).contains("  targets: order-target");
    }

    @Test
    void saysWhichResourcesTheConfigurationDoesNotName() throws IOException {
        // Usually the point of running this: the configuration is short of something and the
        // question is which.
        describe(COMPLETE_CONFIG, someOutputs());

        assertThat(output()).contains("Order Management: not in configuration")
            .contains("Troubleshooting: not in configuration");
    }

    @Test
    void reportsAResourceThatIsAbsentWithoutFailing() throws IOException {
        var args = List.of("--describe-resources",
                "--test-config=" + Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG));
        var runner = runner(args, stacks(null), someOutputs(), runtimes(null), gateways(null, null),
                knowledgeBases(null));

        runner.run(args.toArray(String[]::new));

        // Absence is an answer, not a failure to ask.
        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("not found");
    }

    @Test
    void failsOnlyWhenALookupCouldNotBeMadeAtAll() throws IOException {
        var args = List.of("--describe-resources",
                "--test-config=" + Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG));
        RuntimeDescriptions broken = runtimeId -> {
            throw new ResourceLookupException("User is not authorized to perform bedrock-agentcore:GetAgentRuntime");
        };
        var runner = runner(args, stacks("CREATE_COMPLETE"), someOutputs(), broken, gateways("READY", List.of()),
                knowledgeBases("ACTIVE"));

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("could not be described -- User is not authorized")
            .contains("Some resources could not be described");
    }

    @Test
    void carriesOnAfterOneResourceCouldNotBeDescribed() throws IOException {
        var args = List.of("--describe-resources",
                "--test-config=" + Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG));
        RuntimeDescriptions broken = runtimeId -> {
            throw new ResourceLookupException("denied");
        };
        var runner = runner(args, stacks("CREATE_COMPLETE"), someOutputs(), broken, gateways("READY", List.of()),
                knowledgeBases("ACTIVE"));

        runner.run(args.toArray(String[]::new));

        // The gateways and knowledge bases after it are still described: a sweep that stopped
        // at the first refusal would be worth less than one that finishes.
        assertThat(output()).contains("Knowledge Bases").contains("ACTIVE");
    }
}
