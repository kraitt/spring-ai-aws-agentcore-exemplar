package com.amazonaws.guidance.customersupport.testclient.supervisor;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The supervisor's basic check: signs the test customer in, asks the supervisor an ordinary
 * question, and checks that what came back is shaped like an answer.
 *
 * <p>
 * Selected with {@code --verify-supervisor-basic}. Without it this does nothing and another
 * mode runs instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_SUPERVISOR_BASIC_OPTION}. For the options every
 * check accepts, see {@link DeploymentCheckRunner}.
 *
 * <p>
 * The cheapest of the supervisor checks and the one to reach for first: it costs a model round
 * trip and nothing else -- no waiting for CloudWatch, and no permission to read it. If this
 * fails, every {@code --verify-delegation-*} flag will fail too and for the same reason, so
 * there is little point running them until it passes.
 */
@Component
public class SupervisorBasicVerificationRunner extends DeploymentCheckRunner {

    private final SupervisorBasicValidator validator;

    private final CustomerTokens tokens;

    /**
     * Wired by Spring, signing in through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply a sign-in that needs no credentials.
     */
    @Autowired
    public SupervisorBasicVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SupervisorBasicValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito());
    }

    SupervisorBasicVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SupervisorBasicValidator validator, CheckReporter reporter, CustomerTokens tokens) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.tokens = tokens;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_SUPERVISOR_BASIC_OPTION;
    }

    @Override
    protected String title() {
        return "Test: Supervisor Basic";
    }

    @Override
    protected String subject() {
        return "Checking the supervisor answers...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: supervisor is answering";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: supervisor issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        // Everything the test needs is checked up front: an invocation attempted without one
        // of these fails in a way that says nothing about the supervisor.
        var runtimeArn = config.value(StackOutput.SUPERVISOR_RUNTIME).orElse(null);
        if (runtimeArn == null) {
            return List.of("Supervisor runtime ARN not found in configuration");
        }
        var clientId = config.value(StackOutput.COGNITO_CLIENT).orElse(null);
        if (clientId == null) {
            return List.of("App Client ID not found in configuration");
        }
        var user = config.testUser();
        if (user == null) {
            return List.of("Test user not found in configuration");
        }

        String token;
        try {
            token = tokens.signIn(region, profile, clientId, user);
        }
        catch (AuthenticationException ex) {
            return List.of(ex.getMessage());
        }

        return validator.validate(new InvocationTarget(runtimeArn, region, token, user.customerId()));
    }
}
