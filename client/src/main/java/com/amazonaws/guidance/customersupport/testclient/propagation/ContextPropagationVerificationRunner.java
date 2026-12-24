package com.amazonaws.guidance.customersupport.testclient.propagation;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.CloudWatchRuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.check.CustomerTokens;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogsFactory;
import com.amazonaws.guidance.customersupport.testclient.delegation.ExpectedDelegation;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The context propagation check: asks the supervisor something that makes it delegate, then
 * reads the <em>sub-agent's</em> logs to see what arrived there.
 *
 * <p>
 * It is worth having because it checks the hop the delegation flags stop short of. Those read
 * the supervisor's logs and see a tool being called; this reads the sub-agent's and sees
 * whether the customer, the session and an authenticated request came with it. A supervisor
 * that delegates while dropping the caller's identity passes those and fails this -- and since
 * the sub-agents resolve who is asking from the token they are handed rather than from the
 * query, that failure is the difference between an answer about this customer's orders and an
 * answer about nobody's.
 *
 * <p>
 * Selected with {@code --verify-context-propagation}. Without it this does nothing and another
 * mode runs instead; see
 * {@link SupervisorTestClientApplication#VERIFY_CONTEXT_PROPAGATION_OPTION}. For the options
 * every check accepts, see {@link DeploymentCheckRunner}. It also takes {@code --agent=} to
 * choose which delegation to provoke; see {@link #AGENT_OPTION}.
 */
@Component
public class ContextPropagationVerificationRunner extends DeploymentCheckRunner {

    /**
     * Which delegation to provoke, and so which sub-agent's logs to read: {@code order},
     * {@code personalization}, {@code product}, {@code troubleshooting} or {@code browser}.
     * <p>
     * Named by the short name its delegation already carries -- the one
     * {@code check_delegation_in_logs} takes as {@code target_runtime_name} -- rather than
     * inventing a second vocabulary for the same agents, which is why every
     * {@link ExpectedDelegation} is accepted here as soon as it exists. Defaults to
     * {@code order}, whose query maps onto its agent most directly.
     */
    public static final String AGENT_OPTION = "agent";

    private static final ExpectedDelegation DEFAULT_AGENT = ExpectedDelegation.ORDER_MANAGEMENT;

    private final ContextPropagationValidator validator;

    private final CustomerTokens tokens;

    private final RuntimeLogsFactory logsFactory;

    private final Duration logPropagationPause;

    /**
     * Wired by Spring, signing in and reading logs through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply collaborators that need no credentials,
     * and no pause worth waiting out.
     */
    @Autowired
    public ContextPropagationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            ContextPropagationValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito(),
                CloudWatchRuntimeLogs::forRegion, DEFAULT_AGENT.logPropagationPause());
    }

    ContextPropagationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            ContextPropagationValidator validator, CheckReporter reporter, CustomerTokens tokens,
            RuntimeLogsFactory logsFactory, Duration logPropagationPause) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.tokens = tokens;
        this.logsFactory = logsFactory;
        this.logPropagationPause = logPropagationPause;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_CONTEXT_PROPAGATION_OPTION;
    }

    @Override
    protected String title() {
        return "Test: Context Propagation";
    }

    @Override
    protected String subject() {
        return "Checking the caller's context reaches the sub-agent...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: the caller's context reaches the sub-agent";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: context propagation issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        var requested = agentOption().orElse(null);
        var delegation = requested == null ? DEFAULT_AGENT : resolve(requested).orElse(null);
        if (delegation == null) {
            return List.of("Unknown agent '%s'. Choose one of: %s".formatted(requested, agentNames()));
        }

        // Everything the test needs is resolved up front: an invocation attempted without one
        // of these fails in a way that says nothing about the hand-off.
        var supervisorArn = config.value(StackOutput.SUPERVISOR_RUNTIME).orElse(null);
        if (supervisorArn == null) {
            return List.of("Supervisor runtime ARN not found in configuration");
        }
        var subAgentArn = config.value(delegation.subAgentRuntime()).orElse(null);
        if (subAgentArn == null) {
            return List.of("%s runtime ARN not found in configuration".formatted(delegation.label()));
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

        var supervisor = new InvocationTarget(supervisorArn, region, token, user.customerId());
        try (var logs = logsFactory.open(region, profile)) {
            return validator.validate(delegation, supervisor, subAgentArn, logs, logPropagationPause);
        }
    }

    private Optional<String> agentOption() {
        var values = arguments().getOptionValues(AGENT_OPTION);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    /**
     * @param requested what {@code --agent=} named
     * @return the delegation it names, empty when it names none
     */
    static Optional<ExpectedDelegation> resolve(String requested) {
        var wanted = requested.toLowerCase(Locale.ROOT);
        return Arrays.stream(ExpectedDelegation.values())
            .filter(delegation -> delegation.targetRuntimeName().equals(wanted))
            .findFirst();
    }

    /** @return the names {@code --agent=} accepts, for the message that lists them */
    static String agentNames() {
        return String.join(", ", Arrays.stream(ExpectedDelegation.values())
            .map(ExpectedDelegation::targetRuntimeName)
            .toList());
    }
}
