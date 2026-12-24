package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Prints what the Cognito check finds as it goes.
 *
 * <p>
 * The banner and verdict around these lines are {@link CheckReporter}'s. This class decides
 * nothing about pass or fail -- it renders what it is handed.
 */
@Component
public class CognitoReporter {

    private final CheckReporter reporter;

    public CognitoReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    public void userPoolFound(String name) {
        reporter.line("  User Pool: " + name);
    }

    public void appClientFound(String name, List<String> authFlows) {
        reporter.line("  App Client: " + name);
        reporter.line("  Auth Flows: " + String.join(", ", authFlows));
    }
}
