package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

/**
 * Prints what the Memory check finds as it goes.
 *
 * <p>
 * The banner and verdict around these lines are {@link CheckReporter}'s. This class decides
 * nothing about pass or fail -- it renders what it is handed.
 */
@Component
public class MemoryReporter {

    private final CheckReporter reporter;

    public MemoryReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param memoryId the id the configuration named, echoed so the reader can tell which
     * memory was checked
     * @param memory what the control plane says about it
     */
    public void memoryFound(String memoryId, MemoryDescriptions.MemoryResource memory) {
        reporter.line("  Memory: " + memory.name());
        reporter.line("  ID: " + memoryId);
        reporter.line("  ARN: " + memory.arn());
        reporter.line("  Status: " + memory.status());
    }
}
