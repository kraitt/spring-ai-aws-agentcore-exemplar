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
 * The Runtime validation mode: reads the configuration the setup mode harvested and checks
 * that every AgentCore Runtime it names is ready to be invoked.
 *
 * <p>
 * Selected with {@code --verify-runtimes}. Without it this does nothing and another mode runs
 * instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_RUNTIMES_OPTION}. For the options every check
 * accepts, see {@link DeploymentCheckRunner}.
 */
@Component
public class RuntimeVerificationRunner extends DeploymentCheckRunner {

    private final RuntimeValidator validator;

    private final RuntimeDescriptionsFactory descriptionsFactory;

    /**
     * Wired by Spring, reading the runtimes through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply a reader that needs no credentials.
     */
    @Autowired
    public RuntimeVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            RuntimeValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, BedrockAgentCoreRuntimeDescriptions::forRegion);
    }

    RuntimeVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            RuntimeValidator validator, CheckReporter reporter, RuntimeDescriptionsFactory descriptionsFactory) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.descriptionsFactory = descriptionsFactory;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_RUNTIMES_OPTION;
    }

    @Override
    protected String title() {
        return "Test: AgentCore Runtimes Validation";
    }

    @Override
    protected String subject() {
        return "Checking AgentCore Runtimes...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: All runtimes are ready";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: Runtime validation issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        try (var descriptions = descriptionsFactory.open(region, profile)) {
            return validator.validate(descriptions, config);
        }
    }
}
