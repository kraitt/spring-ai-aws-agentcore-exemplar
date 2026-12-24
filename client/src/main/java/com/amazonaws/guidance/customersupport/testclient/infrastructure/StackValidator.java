package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks that every CloudFormation stack the deployment consists of exists and deployed
 * successfully.
 *
 * <p>
 * Every stack is reported however the ones before it turned out: they are deployed
 * independently, so which of them failed is exactly what the reader needs to know.
 *
 * <p>
 * The stacks come from {@link StackOutput#stackNames()} rather than a list of their own. A
 * hand-kept list drifts: it is easy to leave out {@code ProductRecommendationAgentStack} or
 * {@code TroubleshootingAgentStack}, both of which the setup step harvests from and the
 * gateway and runtime checks depend on. Taking the list from the table the rest of the harness
 * already uses covers all six and keeps them from drifting apart.
 */
@Component
public class StackValidator {

    /**
     * The statuses a stack that deployed successfully reports. Notably not
     * {@code UPDATE_ROLLBACK_COMPLETE}: the stack is intact and readable, but it is running
     * the previous revision, so a check that passed it would say a deployment succeeded when
     * it did not.
     */
    private static final List<String> SUCCESSFUL_STATUSES = List.of("CREATE_COMPLETE", "UPDATE_COMPLETE");

    private final StackReporter reporter;

    public StackValidator(StackReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param descriptions the reader to describe the stacks through
     * @return the issues found, empty when every stack deployed successfully
     */
    public List<String> validate(StackDescriptions descriptions) {
        var issues = new ArrayList<String>();
        for (String stackName : StackOutput.stackNames()) {
            try {
                var status = descriptions.describeStatus(stackName);
                if (status.isEmpty()) {
                    issues.add("%s does not exist".formatted(stackName));
                    continue;
                }
                reporter.stackFound(stackName, status.get());
                if (!SUCCESSFUL_STATUSES.contains(status.get())) {
                    issues.add("%s is not in successful status: %s".formatted(stackName, status.get()));
                }
            }
            catch (ResourceLookupException ex) {
                issues.add("Failed to check %s: %s".formatted(stackName, ex.getMessage()));
            }
        }
        return issues;
    }
}
