package com.amazonaws.guidance.customersupport.testclient.auth;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The authentication check: signs the test customer in through Cognito's administrator flow,
 * answering the first-login challenge if the pool raises one, and optionally creates the user
 * first.
 *
 * <p>
 * Unlike the other checks there is no deployed resource to describe and compare here -- the
 * administrator sign-in either produces a token or it does not, and that is the whole of what
 * this can assert.
 *
 * <p>
 * Selected with {@code --verify-authentication}. Without it this does nothing and another mode
 * runs instead; see {@link SupervisorTestClientApplication#VERIFY_AUTHENTICATION_OPTION}. For
 * the options every check accepts, see {@link DeploymentCheckRunner}. It also takes
 * {@code --create-test-user}, which is off by default because it writes to the deployed user
 * pool; see {@link #CREATE_TEST_USER_OPTION}.
 *
 * <p>
 * This is not how the rest of the harness signs in. Every other check goes through
 * {@link CognitoAuthenticator}, which uses the app client alone and needs no pool
 * administrator; this one needs {@code cognito-idp:AdminInitiateAuth}, and
 * {@code cognito-idp:AdminCreateUser} when creating. The difference is worth knowing about
 * before reading a failure here as a broken deployment: it may be a missing permission on the
 * credentials running the check.
 */
@Component
public class AuthenticationVerificationRunner extends DeploymentCheckRunner {

    /**
     * Creates the test user before signing in, which the pool records permanently.
     * <p>
     * Off by default. Every other {@code --verify-*} flag only reads, and a flag that quietly
     * put a user in a deployed pool would be a poor neighbour to them.
     */
    public static final String CREATE_TEST_USER_OPTION = "create-test-user";

    private final CognitoAdministrationFactory administrators;

    private final AuthenticationReporter reporter;

    /**
     * Wired by Spring, administering the pool through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply an administrator that needs no credentials.
     */
    @Autowired
    public AuthenticationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            CheckReporter frame, AuthenticationReporter reporter) {
        this(arguments, configReader, frame, reporter, CognitoAdministrator::forRegion);
    }

    AuthenticationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            CheckReporter frame, AuthenticationReporter reporter, CognitoAdministrationFactory administrators) {
        super(arguments, configReader, frame);
        this.reporter = reporter;
        this.administrators = administrators;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_AUTHENTICATION_OPTION;
    }

    @Override
    protected String title() {
        return "Test: Authentication";
    }

    @Override
    protected String subject() {
        return "Checking the test customer can sign in...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: the test customer can sign in";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: authentication issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        // Everything the check needs is resolved up front: a sign-in attempted without one of
        // these fails in a way that says nothing about the pool.
        var userPoolId = config.value(StackOutput.COGNITO_USER_POOL).orElse(null);
        if (userPoolId == null) {
            return List.of("User Pool ID not found in configuration");
        }
        var clientId = config.value(StackOutput.COGNITO_CLIENT).orElse(null);
        if (clientId == null) {
            return List.of("App Client ID not found in configuration");
        }
        var user = config.testUser();
        if (user == null) {
            return List.of("Test user not found in configuration");
        }

        try (var administration = administrators.open(region, profile)) {
            return run(administration, userPoolId, clientId, user.email(), user.password());
        }
    }

    private List<String> run(CognitoAdministration administration, String userPoolId, String clientId, String username,
            String password) {
        reporter.stepStarting("Step 1: Test User");
        try {
            if (arguments().containsOption(CREATE_TEST_USER_OPTION)) {
                // The configured password is used as the temporary one, which is what makes
                // the pair work: the challenge answered below promotes this same password to
                // permanent, leaving the user able to sign in the way every other check does.
                var outcome = administration.createTestUser(userPoolId, username, password);
                if (outcome == CognitoAdministration.TestUser.CREATED) {
                    reporter.userCreated(username);
                }
                else {
                    reporter.userAlreadyExisted(username);
                }
            }
            else {
                reporter.userCreationSkipped();
            }
        }
        catch (AuthenticationException ex) {
            return failed(ex.getMessage());
        }

        reporter.stepStarting("Step 2: Sign In");
        reporter.signingIn(username, userPoolId);
        try {
            var signIn = administration.signIn(userPoolId, clientId, username, password);
            if (signIn.passwordSetPermanently()) {
                reporter.firstLoginChallengeAnswered();
            }
            reporter.tokenObtained(signIn.accessToken());
        }
        catch (AuthenticationException ex) {
            return failed(ex.getMessage());
        }
        reporter.stepPassed();
        return List.of();
    }

    private List<String> failed(String issue) {
        reporter.stepFailed(issue);
        return List.of(issue);
    }
}
