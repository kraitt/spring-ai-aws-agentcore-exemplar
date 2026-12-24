package com.amazonaws.guidance.customersupport.testclient.delegation;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogsFactory;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.boot.ApplicationArguments;

import java.time.Duration;
import java.util.List;

/**
 * What every {@code tests/integration/03_supervisor} delegation check does around the test each
 * of those scripts defines: find the supervisor's runtime, sign the test customer in, and run
 * the test against it.
 *
 * <p>
 * Everything the scripts disagree about is in {@link ExpectedDelegation}, so a subclass is its
 * flag and its delegation. Every one of them invokes the same runtime -- the supervisor -- and
 * reads the same log group; what differs is what they ask it and which sub-agent they then
 * expect to see named.
 *
 * <p>
 * Like the sub-agent checks these cost a model round trip, and rather more waiting: fifteen
 * seconds before CloudWatch has anything to read.
 */
abstract class DelegationCheckRunner extends DeploymentCheckRunner {

    private final DelegationValidator validator;

    private final CustomerTokens tokens;

    private final RuntimeLogsFactory logsFactory;

    private final Duration logPropagationPause;

    protected DelegationCheckRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            DelegationValidator validator, CheckReporter reporter, CustomerTokens tokens,
            RuntimeLogsFactory logsFactory, Duration logPropagationPause) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.tokens = tokens;
        this.logsFactory = logsFactory;
        this.logPropagationPause = logPropagationPause;
    }

    /** @return the delegation this check exercises */
    protected abstract ExpectedDelegation delegation();

    /**
     * @return the banner. Worded the other way round from the script's own heading, which
     * {@link DelegationReporter#testStarting} prints underneath it -- the two frame different
     * things and reading the same words twice would suggest something had gone wrong
     */
    @Override
    protected final String title() {
        return "Test: %s Delegation".formatted(delegation().label());
    }

    @Override
    protected final String subject() {
        return "Checking the supervisor delegates to the %s agent...".formatted(delegation().label());
    }

    @Override
    protected final String passedMessage() {
        return "PASSED: supervisor delegates to the %s agent".formatted(delegation().label());
    }

    @Override
    protected final String failedMessage() {
        return "FAILED: %s delegation issues found".formatted(delegation().label());
    }

    @Override
    protected final List<String> check(String region, String profile, SetupConfig config) {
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

        // The sub-agent's own runtime is never invoked here, but the supervisor names it when
        // it hands the work over, so its name is what the logs are read for. Absent from the
        // configuration it is left blank rather than treated as a failure: that costs the
        // check only its ability to recognise this supervisor's handover line, and the tool
        // names a Strands supervisor logs still apply.
        var subAgentRuntimeName = config.value(delegation().subAgentRuntime())
            .map(InvocationTarget::runtimeNameIn)
            .orElse("");

        var target = new InvocationTarget(runtimeArn, region, token, user.customerId());
        try (var logs = logsFactory.open(region, profile)) {
            return validator.validate(delegation(), target, subAgentRuntimeName, logs, logPropagationPause);
        }
    }
}
