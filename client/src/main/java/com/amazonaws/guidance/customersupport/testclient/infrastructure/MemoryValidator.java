package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Checks that the AgentCore Memory resource the agents keep session history in exists and is
 * ACTIVE.
 *
 * <p>
 * The status the service reports is read and compared, rather than printing
 * {@code Status: ACTIVE} as a literal whenever the call succeeds -- which would pass a memory
 * that is {@code CREATING}, {@code FAILED} or {@code DELETING}. Reading it is what makes the
 * check mean what its own output claims.
 */
@Component
public class MemoryValidator {

    /** The only status the agents can store or recall session history in. */
    private static final String HEALTHY_STATUS = "ACTIVE";

    private final MemoryReporter reporter;

    public MemoryValidator(MemoryReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param descriptions the reader to describe the memory through
     * @param config the harvested configuration naming it
     * @return the issues found, empty when the memory is there and active
     */
    public List<String> validate(MemoryDescriptions descriptions, SetupConfig config) {
        var memoryId = config.value(StackOutput.MEMORY).orElse(null);
        if (memoryId == null) {
            return List.of("Memory ID not found in configuration");
        }
        try {
            var memory = descriptions.describe(memoryId);
            if (memory.isEmpty()) {
                return List.of("Memory resource not found: " + memoryId);
            }
            reporter.memoryFound(memoryId, memory.get());
            if (!HEALTHY_STATUS.equals(memory.get().status())) {
                return List.of("Memory resource is not ACTIVE: " + memory.get().status());
            }
            return List.of();
        }
        catch (ResourceLookupException ex) {
            return List.of("Failed to check Memory resource: " + ex.getMessage());
        }
    }
}
