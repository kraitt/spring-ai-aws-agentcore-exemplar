package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

/**
 * Prints what the stack check finds as it goes.
 *
 * <p>
 * The banner and verdict around these lines are {@link CheckReporter}'s. This class decides
 * nothing about pass or fail -- it renders what it is handed.
 */
@Component
public class StackReporter {

    private final CheckReporter reporter;

    public StackReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    public void stackFound(String stackName, String status) {
        reporter.line("  %s: %s".formatted(stackName, status));
    }
}
