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
 * The Troubleshooting agent check: signs the test customer in, invokes the agent's runtime, and
 * reads what it logged to see that it reached the Gateway tools behind its Knowledge Base
 * without logging anything it should not have.
 *
 * <p>
 * Selected with {@code --verify-troubleshooting}. Without it this does nothing and another mode
 * runs instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_TROUBLESHOOTING_OPTION}. For the options every
 * check accepts, see {@link DeploymentCheckRunner}, and for what this one does, see
 * {@link SubAgentCheckRunner}.
 *
 * <p>
 * Its script is the only one that counts a knowledge base query as a tool being used, on top of
 * the invoke and call the others look for -- see {@link ExpectedSubAgent#toolActionPatterns()}.
 */
@Component
public class TroubleshootingVerificationRunner extends SubAgentCheckRunner {

    /**
     * Wired by Spring, signing in and reading logs through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply collaborators that need no credentials,
     * and no pause worth waiting out.
     */
    @Autowired
    public TroubleshootingVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito(),
                CloudWatchRuntimeLogs::forRegion, ExpectedSubAgent.TROUBLESHOOTING.logPropagationPause());
    }

    TroubleshootingVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter, CustomerTokens tokens, RuntimeLogsFactory logsFactory,
            Duration logPropagationPause) {
        super(arguments, configReader, validator, reporter, tokens, logsFactory, logPropagationPause);
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_TROUBLESHOOTING_OPTION;
    }

    @Override
    protected ExpectedSubAgent subAgent() {
        return ExpectedSubAgent.TROUBLESHOOTING;
    }
}
