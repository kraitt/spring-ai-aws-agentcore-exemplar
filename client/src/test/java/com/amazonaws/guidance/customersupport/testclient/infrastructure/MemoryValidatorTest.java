package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.MemoryDescriptions.MemoryResource;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MemoryValidatorTest {

    private static final String MEMORY_ID = "customer_support_memory-1KcWvzF55Y";

    private static final String MEMORY_ARN = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:memory/" + MEMORY_ID;

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final MemoryValidator validator = new MemoryValidator(
            new MemoryReporter(new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8))));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return a configuration naming the memory, as a complete setup run leaves it */
    private static SetupConfig deployedMemory() {
        return SetupConfig.of("eu-west-1", Map.of(StackOutput.MEMORY, MEMORY_ID));
    }

    private static MemoryDescriptions describing(String status) {
        return memoryId -> Optional.of(new MemoryResource("customer_support_memory", MEMORY_ARN, status));
    }

    @Test
    void passesAnActiveMemory() {
        var issues = validator.validate(describing("ACTIVE"), deployedMemory());

        assertThat(issues).isEmpty();
        assertThat(output()).contains("  Memory: customer_support_memory")
            .contains("  ID: " + MEMORY_ID)
            .contains("  ARN: " + MEMORY_ARN)
            .contains("  Status: ACTIVE");
    }

    @Test
    void failsAMemoryThatIsNotActive() {
        // Printing "Status: ACTIVE" as a literal would pass this; the status the service
        // reports is read and compared instead, which is worth pinning.
        var issues = validator.validate(describing("CREATING"), deployedMemory());

        assertThat(issues).containsExactly("Memory resource is not ACTIVE: CREATING");
        assertThat(output()).contains("  Status: CREATING");
    }

    @Test
    void failsAMemoryThatDoesNotExist() {
        MemoryDescriptions absent = memoryId -> Optional.empty();

        assertThat(validator.validate(absent, deployedMemory()))
            .containsExactly("Memory resource not found: " + MEMORY_ID);
        assertThat(output()).isEmpty();
    }

    @Test
    void reportsAMemoryThatCouldNotBeDescribed() {
        MemoryDescriptions failing = memoryId -> {
            throw new ResourceLookupException("User is not authorized to perform: bedrock-agentcore:GetMemory");
        };

        assertThat(validator.validate(failing, deployedMemory())).containsExactly(
                "Failed to check Memory resource: User is not authorized to perform: bedrock-agentcore:GetMemory");
    }

    @Test
    void failsWhenTheConfigurationNamesNoMemory() {
        var issues = validator.validate(describing("ACTIVE"), SetupConfig.of("eu-west-1", Map.of()));

        assertThat(issues).containsExactly("Memory ID not found in configuration");
        assertThat(output()).isEmpty();
    }

    @Test
    void describesTheMemoryTheConfigurationNames() {
        var described = new ArrayList<String>();
        MemoryDescriptions recording = memoryId -> {
            described.add(memoryId);
            return Optional.of(new MemoryResource("customer_support_memory", MEMORY_ARN, "ACTIVE"));
        };

        validator.validate(recording, deployedMemory());

        assertThat(described).containsExactly(MEMORY_ID);
    }
}
