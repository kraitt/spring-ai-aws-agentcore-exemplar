package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CloudWatchRuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogsFactory;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The Browser agent check: signs the test customer in, invokes the agent's runtime with a web
 * address to look up, and reads what it logged to see that it opened a browser session and
 * captured the page.
 *
 * <p>
 * Selected with {@code --verify-browser}. Without it this does nothing and another mode runs
 * instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_BROWSER_OPTION}. For the options every check
 * accepts, see {@link DeploymentCheckRunner}, and for what this one does, see
 * {@link SubAgentCheckRunner}.
 *
 * <p>
 * The one check whose agent has no Gateway, which the second test's "Gateway Tool Usage"
 * heading does not know: its evidence is a screenshot line rather than a gateway hop -- see
 * {@link ExpectedSubAgent#BROWSER}. It is also the only agent whose runtime ARN is optional in
 * the harvested configuration, so this is the check that fails when a deployment predates it
 * rather than the harvest.
 */
@Component
public class BrowserVerificationRunner extends SubAgentCheckRunner {

    /**
     * Wired by Spring, signing in and reading logs through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply collaborators that need no credentials,
     * and no pause worth waiting out.
     */
    @Autowired
    public BrowserVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito(),
                CloudWatchRuntimeLogs::forRegion, ExpectedSubAgent.BROWSER.logPropagationPause());
    }

    BrowserVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter, CustomerTokens tokens, RuntimeLogsFactory logsFactory,
            Duration logPropagationPause) {
        super(arguments, configReader, validator, reporter, tokens, logsFactory, logPropagationPause);
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_BROWSER_OPTION;
    }

    @Override
    protected ExpectedSubAgent subAgent() {
        return ExpectedSubAgent.BROWSER;
    }
}
