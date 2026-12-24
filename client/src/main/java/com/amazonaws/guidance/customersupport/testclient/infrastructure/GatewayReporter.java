package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Prints what the Gateway check finds as it goes.
 *
 * <p>
 * The banner and verdict around these lines are {@link CheckReporter}'s. This class decides
 * nothing about pass or fail -- it renders what it is handed.
 */
@Component
public class GatewayReporter {

    private final CheckReporter reporter;

    public GatewayReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    public void gatewayFound(String label, String status) {
        reporter.line("  %s Gateway: %s".formatted(label, status));
    }

    /** @param targetNames the targets the gateway carries, which may be none */
    public void targetsFound(List<String> targetNames) {
        reporter.line("    Targets: " + String.join(", ", targetNames));
    }
}
