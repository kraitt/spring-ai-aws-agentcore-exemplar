package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogsFactory;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.boot.ApplicationArguments;

import java.time.Duration;
import java.util.List;

/**
 * What every {@code tests/integration/02_sub_agents} check does around the two tests each of
 * those scripts defines: find the agent's runtime, sign the test customer in, and run the
 * tests against it.
 *
 * <p>
 * Everything the scripts disagree about is in {@link ExpectedSubAgent}, so a subclass is its
 * flag and its agent. Unlike the infrastructure checks these cost a model round trip and ten
 * to twenty seconds of waiting, since CloudWatch has to catch up before there is anything to
 * read.
 */
abstract class SubAgentCheckRunner extends DeploymentCheckRunner {

    private final SubAgentValidator validator;

    private final CustomerTokens tokens;

    private final RuntimeLogsFactory logsFactory;

    private final Duration logPropagationPause;

    protected SubAgentCheckRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter, CustomerTokens tokens, RuntimeLogsFactory logsFactory,
            Duration logPropagationPause) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.tokens = tokens;
        this.logsFactory = logsFactory;
        this.logPropagationPause = logPropagationPause;
    }

    /** @return the agent this check exercises */
    protected abstract ExpectedSubAgent subAgent();

    @Override
    protected final String title() {
        return "Test: %s Agent".formatted(subAgent().label());
    }

    @Override
    protected final String subject() {
        return "Checking the %s agent...".formatted(subAgent().label());
    }

    @Override
    protected final String passedMessage() {
        return "PASSED: %s agent is working".formatted(subAgent().label());
    }

    @Override
    protected final String failedMessage() {
        return "FAILED: %s agent issues found".formatted(subAgent().label());
    }

    @Override
    protected final List<String> check(String region, String profile, SetupConfig config) {
        var subAgent = subAgent();

        // Everything the tests need is checked up front: an invocation attempted without one
        // of these fails in a way that says nothing about the agent.
        var runtimeArn = config.value(subAgent.output()).orElse(null);
        if (runtimeArn == null) {
            return List.of("%s runtime ARN not found in configuration".formatted(subAgent.label()));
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

        var target = new InvocationTarget(runtimeArn, region, token, user.customerId());
        try (var logs = logsFactory.open(region, profile)) {
            return validator.validate(subAgent, target, logs, logPropagationPause);
        }
    }
}
