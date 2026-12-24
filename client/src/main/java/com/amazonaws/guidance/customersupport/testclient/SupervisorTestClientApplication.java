package com.amazonaws.guidance.customersupport.testclient;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.List;

/**
 * Command-line harness for the deployed customer support system, with a mode per flag.
 *
 */
@SpringBootApplication
public class SupervisorTestClientApplication {

    /**
     * Selects the setup mode. Every mode is a {@code CommandLineRunner}, and each checks the
     * command line so exactly one of them does any work.
     */
    public static final String SETUP_OPTION = "setup";

    /**
     * Selects the test user setup mode, which is the one mode that writes to the deployed user
     * pool rather than only reading it.
     */
    public static final String SETUP_TEST_USERS_OPTION = "setup-test-users";

    /** Selects the Cognito validation mode. */
    public static final String VERIFY_COGNITO_OPTION = "verify-cognito";

    /** Selects the Gateway validation mode. */
    public static final String VERIFY_GATEWAYS_OPTION = "verify-gateways";

    /** Selects the Knowledge Base validation mode. */
    public static final String VERIFY_KNOWLEDGE_BASES_OPTION = "verify-knowledge-bases";

    /** Selects the Memory validation mode. */
    public static final String VERIFY_MEMORY_OPTION = "verify-memory";

    /** Selects the Runtime validation mode. */
    public static final String VERIFY_RUNTIMES_OPTION = "verify-runtimes";

    /** Selects the CloudFormation stack validation mode. */
    public static final String VERIFY_STACKS_OPTION = "verify-stacks";

    /** Selects the Order Management agent check. */
    public static final String VERIFY_ORDER_MANAGEMENT_OPTION = "verify-order-management";

    /** Selects the Personalization agent check. */
    public static final String VERIFY_PERSONALIZATION_OPTION = "verify-personalization";

    /** Selects the Product Recommendation agent check. */
    public static final String VERIFY_PRODUCT_RECOMMENDATION_OPTION = "verify-product-recommendation";

    /** Selects the Troubleshooting agent check. */
    public static final String VERIFY_TROUBLESHOOTING_OPTION = "verify-troubleshooting";

    /** Selects the Browser agent check. */
    public static final String VERIFY_BROWSER_OPTION = "verify-browser";

    /** Selects the supervisor's Order Management delegation check. */
    public static final String VERIFY_DELEGATION_ORDER_OPTION = "verify-delegation-order";

    /** Selects the supervisor's Personalization delegation check. */
    public static final String VERIFY_DELEGATION_PERSONALIZATION_OPTION = "verify-delegation-personalization";

    /** Selects the supervisor's Product Recommendation delegation check. */
    public static final String VERIFY_DELEGATION_PRODUCT_OPTION = "verify-delegation-product";

    /** Selects the supervisor's Troubleshooting delegation check. */
    public static final String VERIFY_DELEGATION_TROUBLESHOOTING_OPTION = "verify-delegation-troubleshooting";

    /** Selects the supervisor's Browser delegation check. */
    public static final String VERIFY_DELEGATION_BROWSER_OPTION = "verify-delegation-browser";

    /** Selects the supervisor's basic check. */
    public static final String VERIFY_SUPERVISOR_BASIC_OPTION = "verify-supervisor-basic";

    /** Selects the authentication check. */
    public static final String VERIFY_AUTHENTICATION_OPTION = "verify-authentication";

    /** Selects the resource description mode. */
    public static final String DESCRIBE_RESOURCES_OPTION = "describe-resources";

    /** Selects the configuration check, the one mode that talks to nothing. */
    public static final String VERIFY_CONFIG_OPTION = "verify-config";

    /** Selects the context propagation check. */
    public static final String VERIFY_CONTEXT_PROPAGATION_OPTION = "verify-context-propagation";

    /** Selects the structure check, which holds the harness up against itself. */
    public static final String VERIFY_STRUCTURE_OPTION = "verify-structure";

    /** Selects the agent log mode, the other one that reports without judging. */
    public static final String SHOW_AGENT_LOGS_OPTION = "show-agent-logs";

    /**
     * Every flag that selects a mode other than the scenario harness, so adding one does not
     * mean touching {@link TestRunner} as well.
     */
    private static final List<String> MODE_OPTIONS = List.of(SETUP_OPTION, SETUP_TEST_USERS_OPTION,
            VERIFY_COGNITO_OPTION, VERIFY_GATEWAYS_OPTION, VERIFY_KNOWLEDGE_BASES_OPTION, VERIFY_MEMORY_OPTION,
            VERIFY_RUNTIMES_OPTION,
            VERIFY_STACKS_OPTION, VERIFY_ORDER_MANAGEMENT_OPTION, VERIFY_PERSONALIZATION_OPTION,
            VERIFY_PRODUCT_RECOMMENDATION_OPTION, VERIFY_TROUBLESHOOTING_OPTION, VERIFY_BROWSER_OPTION,
            VERIFY_DELEGATION_ORDER_OPTION,
            VERIFY_DELEGATION_PERSONALIZATION_OPTION, VERIFY_DELEGATION_PRODUCT_OPTION,
            VERIFY_DELEGATION_TROUBLESHOOTING_OPTION, VERIFY_DELEGATION_BROWSER_OPTION,
            VERIFY_SUPERVISOR_BASIC_OPTION, VERIFY_AUTHENTICATION_OPTION,
            DESCRIBE_RESOURCES_OPTION, VERIFY_CONFIG_OPTION, VERIFY_CONTEXT_PROPAGATION_OPTION,
            VERIFY_STRUCTURE_OPTION, SHOW_AGENT_LOGS_OPTION);

    private static final String DEFAULT_REGION = "eu-west-1";

    public static void main(String[] args) {
        // The run is wrapped rather than left to Boot's default so the exit code the
        // runners report as ExitCodeGenerators actually reaches the shell -- CI needs a
        // non-zero status when a scenario or the setup fails.
        System.exit(SpringApplication.exit(SpringApplication.run(SupervisorTestClientApplication.class, args)));
    }

    /**
     * @return the region to work in when no {@code --region} was given: {@code AWS_REGION} if
     * set, which is what the AWS CLI reads too, else the SDK's usual default
     */
    public static String defaultRegion() {
        return System.getenv().getOrDefault("AWS_REGION", DEFAULT_REGION);
    }

    /**
     * @param arguments the parsed command line
     * @return whether the scenario harness is the mode selected, which it is unless a flag
     * names another one
     */
    public static boolean scenariosSelected(ApplicationArguments arguments) {
        return MODE_OPTIONS.stream().noneMatch(arguments::containsOption);
    }

    /**
     * @return every flag that selects a mode other than the scenario harness. Exposed so the
     * structure check can hold this list against the modes the container actually built: a
     * mode missing from here runs alongside the scenario harness rather than instead of it,
     * and an entry here that no mode claims is a flag that silently does nothing
     */
    public static List<String> modeOptions() {
        return MODE_OPTIONS;
    }
}
