package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks that every AgentCore Runtime the deployment declares is ready to be invoked.
 *
 * <p>
 * Every runtime is reported however the ones before it turned out: they are deployed
 * independently, so which of them is not ready is exactly what the reader needs to know.
 */
@Component
public class RuntimeValidator {

    /**
     * The statuses a runtime can be invoked in. All three are accepted; which one a given
     * service version reports is not something a deployment check should have an opinion
     * about.
     */
    private static final List<String> READY_STATUSES = List.of("ACTIVE", "AVAILABLE", "READY");

    private final RuntimeReporter reporter;

    public RuntimeValidator(RuntimeReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param descriptions the reader to describe the runtimes through
     * @param config the harvested configuration naming them
     * @return the issues found, empty when every runtime is ready
     */
    public List<String> validate(RuntimeDescriptions descriptions, SetupConfig config) {
        var issues = new ArrayList<String>();
        for (ExpectedRuntime runtime : ExpectedRuntime.values()) {
            var arn = config.value(runtime.output()).orElse(null);
            if (arn == null) {
                issues.add("%s runtime ARN not found in configuration".formatted(runtime.label()));
                continue;
            }
            var runtimeId = runtimeIdIn(arn);
            try {
                check(descriptions, runtime, runtimeId, issues);
            }
            catch (ResourceLookupException ex) {
                issues.add("Failed to check %s runtime: %s".formatted(runtime.label(), ex.getMessage()));
            }
        }
        return issues;
    }

    /**
     * Checks one runtime, adding what is wrong with it to {@code issues}.
     * @param descriptions the reader to describe it through
     * @param runtime the runtime being checked
     * @param runtimeId its id
     * @param issues the issues found so far, appended to
     */
    private void check(RuntimeDescriptions descriptions, ExpectedRuntime runtime, String runtimeId,
            List<String> issues) {
        var status = descriptions.describeStatus(runtimeId);
        if (status.isEmpty()) {
            // The id rather than the ARN: it is what was asked for, and what anyone checking
            // by hand would pass to the console or the CLI.
            issues.add("%s runtime not found: %s".formatted(runtime.label(), runtimeId));
            return;
        }
        reporter.runtimeFound(runtime.label(), status.get());
        if (!READY_STATUSES.contains(status.get())) {
            issues.add("%s runtime is not ready: %s".formatted(runtime.label(), status.get()));
        }
    }

    /**
     * @param arn a runtime ARN, as the configuration records it
     * @return the runtime id {@code GetAgentRuntime} takes: the segment after the last slash,
     * which is the whole value when there is none, so an id recorded in place of an ARN still
     * works
     */
    static String runtimeIdIn(String arn) {
        return arn.substring(arn.lastIndexOf('/') + 1);
    }
}
