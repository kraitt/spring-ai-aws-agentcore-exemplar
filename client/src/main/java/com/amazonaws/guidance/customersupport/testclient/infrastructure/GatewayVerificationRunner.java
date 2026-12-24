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
 * The Gateway validation mode: reads the configuration the setup mode harvested and checks
 * that every Gateway it names is active and carries the targets the agents call.
 *
 * <p>
 * Selected with {@code --verify-gateways}. Without it this does nothing and another mode runs
 * instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_GATEWAYS_OPTION}. For the options every check
 * accepts, see {@link DeploymentCheckRunner}.
 */
@Component
public class GatewayVerificationRunner extends DeploymentCheckRunner {

    private final GatewayValidator validator;

    private final GatewayDescriptionsFactory descriptionsFactory;

    /**
     * Wired by Spring, reading the gateways through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply a reader that needs no credentials.
     */
    @Autowired
    public GatewayVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            GatewayValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, BedrockAgentCoreGatewayDescriptions::forRegion);
    }

    GatewayVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            GatewayValidator validator, CheckReporter reporter, GatewayDescriptionsFactory descriptionsFactory) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.descriptionsFactory = descriptionsFactory;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_GATEWAYS_OPTION;
    }

    @Override
    protected String title() {
        return "Test: Gateways Validation";
    }

    @Override
    protected String subject() {
        return "Checking Gateways...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: All gateways are active with expected targets";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: Gateway validation issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        try (var descriptions = descriptionsFactory.open(region, profile)) {
            return validator.validate(descriptions, config);
        }
    }
}
