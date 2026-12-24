package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The stack validation mode: checks that every CloudFormation stack the deployment consists
 * of exists and deployed successfully.
 *
 * <p>
 * Selected with {@code --verify-stacks}. Without it this does nothing and another mode runs
 * instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_STACKS_OPTION}. For the options every check
 * accepts, see {@link DeploymentCheckRunner}.
 *
 * <p>
 * Of everything the harvested configuration holds this check reads only the region: the stacks
 * are what produced the rest of it, so their names are known without it. It is still read from
 * the same file as every other check, so all of them agree on which deployment is being
 * looked at.
 */
@Component
public class StackVerificationRunner extends DeploymentCheckRunner {

    private final StackValidator validator;

    private final StackDescriptionsFactory descriptionsFactory;

    /**
     * Wired by Spring, reading CloudFormation through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply a reader that needs no credentials.
     */
    @Autowired
    public StackVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            StackValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CloudFormationStackDescriptions::forRegion);
    }

    StackVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader, StackValidator validator,
            CheckReporter reporter, StackDescriptionsFactory descriptionsFactory) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.descriptionsFactory = descriptionsFactory;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_STACKS_OPTION;
    }

    @Override
    protected String title() {
        return "Test: CloudFormation Stacks Validation";
    }

    @Override
    protected String subject() {
        return "Checking CloudFormation stacks...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: All stacks are in successful status";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: Stack validation issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        try (var descriptions = descriptionsFactory.open(region, profile)) {
            return validator.validate(descriptions);
        }
    }
}
