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
 * The Order Management agent check: signs the test customer in, invokes the agent's runtime,
 * and reads what it logged to see that it reached its Gateway tools without logging anything
 * it should not have.
 *
 * <p>
 * Selected with {@code --verify-order-management}. Without it this does nothing and another
 * mode runs instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_ORDER_MANAGEMENT_OPTION}. For the options
 * every check accepts, see {@link DeploymentCheckRunner}, and for what this one does, see
 * {@link SubAgentCheckRunner}.
 */
@Component
public class OrderManagementVerificationRunner extends SubAgentCheckRunner {

    /**
     * Wired by Spring, signing in and reading logs through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply collaborators that need no credentials,
     * and no pause worth waiting out.
     */
    @Autowired
    public OrderManagementVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito(),
                CloudWatchRuntimeLogs::forRegion, ExpectedSubAgent.ORDER_MANAGEMENT.logPropagationPause());
    }

    OrderManagementVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter, CustomerTokens tokens, RuntimeLogsFactory logsFactory,
            Duration logPropagationPause) {
        super(arguments, configReader, validator, reporter, tokens, logsFactory, logPropagationPause);
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_ORDER_MANAGEMENT_OPTION;
    }

    @Override
    protected ExpectedSubAgent subAgent() {
        return ExpectedSubAgent.ORDER_MANAGEMENT;
    }
}
