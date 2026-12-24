package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeValidatorTest {

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final RuntimeValidator validator = new RuntimeValidator(
            new RuntimeReporter(new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8))));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return the id at the end of a runtime's ARN, which is what the check looks it up by */
    private static String idOf(ExpectedRuntime runtime) {
        return runtime.name().toLowerCase() + "-a1B2c3D4e5";
    }

    /** @return the ARN the configuration records for a runtime */
    private static String arnOf(ExpectedRuntime runtime) {
        return "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/" + idOf(runtime);
    }

    /** @return a configuration naming every runtime, as a complete setup run leaves it */
    private static SetupConfig everyRuntime() {
        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        for (ExpectedRuntime runtime : ExpectedRuntime.values()) {
            outputs.put(runtime.output(), arnOf(runtime));
        }
        return SetupConfig.of("eu-west-1", outputs);
    }

    /** @return a reader answering as a healthy deployment would */
    private static RuntimeDescriptions healthy() {
        return runtimeId -> Optional.of("READY");
    }

    /** @return a reader answering as a healthy deployment would, the named runtime aside */
    private static RuntimeDescriptions healthyExcept(ExpectedRuntime runtime,
            Function<String, Optional<String>> answer) {
        return runtimeId -> idOf(runtime).equals(runtimeId) ? answer.apply(runtimeId) : Optional.of("READY");
    }

    @Test
    void passesADeploymentWhereEveryRuntimeIsReady() {
        var issues = validator.validate(healthy(), everyRuntime());

        assertThat(issues).isEmpty();
        assertThat(output()).contains("  Supervisor: READY")
            .contains("  Order Management: READY")
            .contains("  Personalization: READY")
            .contains("  Product Recommendation: READY")
            .contains("  Troubleshooting: READY")
            .contains("  Browser: READY");
    }

    @Test
    void acceptsEveryStatusThatMeansInvokable() {
        for (String status : new String[] { "ACTIVE", "AVAILABLE", "READY" }) {
            RuntimeDescriptions ready = runtimeId -> Optional.of(status);

            assertThat(validator.validate(ready, everyRuntime())).as("status %s", status).isEmpty();
        }
    }

    @Test
    void failsARuntimeThatIsNotReady() {
        var updating = healthyExcept(ExpectedRuntime.SUPERVISOR, id -> Optional.of("UPDATING"));

        var issues = validator.validate(updating, everyRuntime());

        assertThat(issues).containsExactly("Supervisor runtime is not ready: UPDATING");
        // Reported either way: the reader needs to see what state it is actually in.
        assertThat(output()).contains("  Supervisor: UPDATING");
    }

    @Test
    void failsARuntimeThatDoesNotExist() {
        var absent = healthyExcept(ExpectedRuntime.PERSONALIZATION, id -> Optional.empty());

        // The id, not the ARN: it is what was looked up.
        assertThat(validator.validate(absent, everyRuntime()))
            .containsExactly("Personalization runtime not found: " + idOf(ExpectedRuntime.PERSONALIZATION));
    }

    @Test
    void reportsARuntimeThatCouldNotBeDescribed() {
        var failing = healthyExcept(ExpectedRuntime.TROUBLESHOOTING, id -> {
            throw new ResourceLookupException("User is not authorized to perform: bedrock-agentcore:GetAgentRuntime");
        });

        assertThat(validator.validate(failing, everyRuntime())).containsExactly(
                "Failed to check Troubleshooting runtime: "
                        + "User is not authorized to perform: bedrock-agentcore:GetAgentRuntime");
    }

    @Test
    void failsWhenTheConfigurationNamesNoRuntimeAtAll() {
        var issues = validator.validate(healthy(), SetupConfig.of("eu-west-1", Map.of()));

        assertThat(issues).containsExactly("Supervisor runtime ARN not found in configuration",
                "Order Management runtime ARN not found in configuration",
                "Personalization runtime ARN not found in configuration",
                "Product Recommendation runtime ARN not found in configuration",
                "Troubleshooting runtime ARN not found in configuration",
                "Browser runtime ARN not found in configuration");
        assertThat(output()).isEmpty();
    }

    @Test
    void keepsCheckingTheOtherRuntimesAfterOneFails() {
        var twoBroken = healthyExcept(ExpectedRuntime.SUPERVISOR, id -> Optional.empty());
        var config = everyRuntime();

        var issues = validator.validate(twoBroken, config);

        assertThat(issues).containsExactly("Supervisor runtime not found: " + idOf(ExpectedRuntime.SUPERVISOR));
        assertThat(output()).contains("  Order Management: READY").contains("  Troubleshooting: READY");
    }

    @Test
    void looksEachRuntimeUpByTheIdAtTheEndOfItsArn() {
        var described = new ArrayList<String>();
        RuntimeDescriptions recording = runtimeId -> {
            described.add(runtimeId);
            return Optional.of("READY");
        };

        validator.validate(recording, everyRuntime());

        assertThat(described).containsExactly(idOf(ExpectedRuntime.SUPERVISOR), idOf(ExpectedRuntime.ORDER_MANAGEMENT),
                idOf(ExpectedRuntime.PERSONALIZATION), idOf(ExpectedRuntime.PRODUCT_RECOMMENDATION),
                idOf(ExpectedRuntime.TROUBLESHOOTING), idOf(ExpectedRuntime.BROWSER));
    }

    @Test
    void takesTheIdAfterTheLastSlashOfAnArn() {
        assertThat(RuntimeValidator.runtimeIdIn(
                "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/customer_support_supervisor-a1B2c3D4e5"))
            .isEqualTo("customer_support_supervisor-a1B2c3D4e5");
    }

    @Test
    void takesAValueWithNoSlashAsAnIdAlready() {
        // A configuration hand-edited to hold an id rather than an ARN still works: taking the
        // last slash-separated segment leaves a bare id untouched.
        assertThat(RuntimeValidator.runtimeIdIn("customer_support_supervisor-a1B2c3D4e5"))
            .isEqualTo("customer_support_supervisor-a1B2c3D4e5");
    }
}
