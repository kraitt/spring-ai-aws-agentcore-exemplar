package com.amazonaws.guidance.customersupport.testclient.delegation;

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
 * The supervisor's Personalization delegation check: signs the test customer in, asks the
 * supervisor about their own preferences and browsing history, and reads what the supervisor
 * logged to see that it handed the work to the Personalization agent rather than answering by
 * itself.
 *
 * <p>
 * Selected with {@code --verify-delegation-personalization}. Without it this does nothing and
 * another mode runs instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_DELEGATION_PERSONALIZATION_OPTION}. For the
 * options every check accepts, see {@link DeploymentCheckRunner}, and for what this one does,
 * see {@link DelegationCheckRunner}.
 *
 * <p>
 * Its script reads a log window starting at the invocation where the order script starts a
 * minute earlier, which makes this the stricter of the two: a delegation an earlier run
 * provoked cannot be mistaken for this one's. The patterns it looks for are still the script's
 * own, and do not match what this repository's Java supervisor logs -- see
 * {@link DelegationEvidence}.
 */
@Component
public class PersonalizationDelegationVerificationRunner extends DelegationCheckRunner {

    /**
     * Wired by Spring, signing in and reading logs through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply collaborators that need no credentials,
     * and no pause worth waiting out.
     */
    @Autowired
    public PersonalizationDelegationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            DelegationValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito(),
                CloudWatchRuntimeLogs::forRegion, ExpectedDelegation.PERSONALIZATION.logPropagationPause());
    }

    PersonalizationDelegationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            DelegationValidator validator, CheckReporter reporter, CustomerTokens tokens,
            RuntimeLogsFactory logsFactory, Duration logPropagationPause) {
        super(arguments, configReader, validator, reporter, tokens, logsFactory, logPropagationPause);
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_DELEGATION_PERSONALIZATION_OPTION;
    }

    @Override
    protected ExpectedDelegation delegation() {
        return ExpectedDelegation.PERSONALIZATION;
    }
}
