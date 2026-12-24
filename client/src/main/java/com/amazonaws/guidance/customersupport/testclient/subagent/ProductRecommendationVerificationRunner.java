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
 * The Product Recommendation agent check: signs the test customer in, invokes the agent's
 * runtime, and reads what it logged to see that it reached the Gateway tools behind its
 * organic and sponsored recommendations without logging anything it should not have.
 *
 * <p>
 * Selected with {@code --verify-product-recommendation}. Without it this does nothing and
 * another mode runs instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_PRODUCT_RECOMMENDATION_OPTION}. For the options
 * every check accepts, see {@link DeploymentCheckRunner}, and for what this one does, see
 * {@link SubAgentCheckRunner}.
 *
 * <p>
 * This is the slowest of the checks: its script waits twenty seconds for logs rather than ten,
 * having two gateways to fan out to before it says anything.
 */
@Component
public class ProductRecommendationVerificationRunner extends SubAgentCheckRunner {

    /**
     * Wired by Spring, signing in and reading logs through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply collaborators that need no credentials,
     * and no pause worth waiting out.
     */
    @Autowired
    public ProductRecommendationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, CustomerTokens.fromCognito(),
                CloudWatchRuntimeLogs::forRegion, ExpectedSubAgent.PRODUCT_RECOMMENDATION.logPropagationPause());
    }

    ProductRecommendationVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            SubAgentValidator validator, CheckReporter reporter, CustomerTokens tokens, RuntimeLogsFactory logsFactory,
            Duration logPropagationPause) {
        super(arguments, configReader, validator, reporter, tokens, logsFactory, logPropagationPause);
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_PRODUCT_RECOMMENDATION_OPTION;
    }

    @Override
    protected ExpectedSubAgent subAgent() {
        return ExpectedSubAgent.PRODUCT_RECOMMENDATION;
    }
}
