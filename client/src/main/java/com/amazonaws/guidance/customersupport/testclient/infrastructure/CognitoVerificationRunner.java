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
 * The Cognito validation mode: reads the configuration the setup mode harvested and checks
 * that the user pool and app client it names exist and allow the auth flow the tests sign in
 * with.
 *
 * <p>
 * Selected with {@code --verify-cognito}. Without it this does nothing and another mode runs
 * instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_COGNITO_OPTION}. For the options every check
 * accepts, see {@link DeploymentCheckRunner}.
 */
@Component
public class CognitoVerificationRunner extends DeploymentCheckRunner {

    private final CognitoValidator validator;

    private final CognitoDescriptionsFactory descriptionsFactory;

    /**
     * Wired by Spring, reading Cognito through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply a reader that needs no credentials.
     */
    @Autowired
    public CognitoVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            CognitoValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CognitoIdentityProviderDescriptions::forRegion);
    }

    CognitoVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            CognitoValidator validator, CheckReporter reporter, CognitoDescriptionsFactory descriptionsFactory) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.descriptionsFactory = descriptionsFactory;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_COGNITO_OPTION;
    }

    @Override
    protected String title() {
        return "Test: Cognito Configuration Validation";
    }

    @Override
    protected String subject() {
        return "Checking Cognito configuration...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: Cognito is properly configured";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: Cognito validation issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        try (var descriptions = descriptionsFactory.open(region, profile)) {
            return validator.validate(descriptions, config);
        }
    }
}
