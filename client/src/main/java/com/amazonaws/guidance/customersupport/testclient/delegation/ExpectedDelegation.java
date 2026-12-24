package com.amazonaws.guidance.customersupport.testclient.delegation;

import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;

import java.time.Duration;

/**
 * A delegation the harness can check: which sub-agent the supervisor is expected to hand a
 * query to, what query provokes it, and how the script that checks it names the target.
 *
 * <p>
 * One constant per script under {@code tests/integration/03_supervisor} that checks a
 * delegation, plus {@link #BROWSER}, which has no script to be ported from. The query is copied
 * from each, since which sub-agent the supervisor reaches for is entirely a matter of what it
 * was asked.
 *
 * <p>
 * {@code targetRuntimeName} is the short name the script passes {@code check_delegation_in_logs}
 * as {@code target_runtime_name} -- "order" rather than "order management" -- and it is not a
 * label but part of the check: the tool names looked for in the logs are built from it. See
 * {@link DelegationEvidence#in}.
 *
 * <p>
 * As with the sub-agent scripts, these are near-copies of each other that have drifted, and the
 * last three columns are where they disagree: how far before the invocation the log window
 * opens, and how the session is named. None of the differences looks deliberate, but each
 * script's pass or fail is what this harness reproduces, so they are recorded here per
 * delegation rather than smoothed over.
 */
public enum ExpectedDelegation {

    /**
     * An order query should reach the Order Management agent. Reads a window starting a minute
     * before the invocation, and names its session with a trailing {@code -session}.
     */
    ORDER_MANAGEMENT("Order Management", "order", StackOutput.ORDER_MANAGEMENT_RUNTIME, "delegation-order",
            "-session", "Show me my order history and current order status", Duration.ofSeconds(15),
            Duration.ofMinutes(1)),

    /**
     * A question about the customer's own preferences should reach the Personalization agent.
     * Reads a window starting at the invocation, and names its session without a suffix.
     */
    PERSONALIZATION("Personalization", "personalization", StackOutput.PERSONALIZATION_RUNTIME,
            "delegation-personalization", "", "What are my preferences and browsing history?",
            Duration.ofSeconds(15), Duration.ZERO),

    /**
     * A request for recommendations should reach the Product Recommendation agent. Named
     * "product" rather than "product_recommendation", which is why a
     * {@code _recommendation_tool} suffix is spelled out at all -- this is the only check whose
     * short name does not simply prefix its agent's tool. Otherwise it matches the
     * personalization check: a window opening at the invocation, and no session suffix.
     *
     * <p>
     * The query names the catalog fields {@code findProductRecommendations} is advertised to
     * return -- prices and ratings -- which is what keeps it inside that tool's scope: the tool
     * description offers "product suggestions from catalog with pricing, ratings, and
     * availability".
     *
     * <p>
     * It used to ask {@code "Can you recommend some products for me based on my interests?"},
     * which this check failed on roughly one run in five. That phrasing left the supervisor two
     * defensible readings: "my interests" is what the Personalization agent holds, so runs
     * routed Personalization first and sometimes stopped there, and sometimes the supervisor
     * answered the whole thing itself in under two seconds without calling any tool. Neither is
     * a supervisor fault -- a request for recommendations "based on my interests" genuinely
     * does straddle the two agents -- so the query was moved onto the catalog wording rather
     * than the supervisor changed, as the troubleshooting query was.
     */
    PRODUCT_RECOMMENDATION("Product Recommendation", "product", StackOutput.PRODUCT_RECOMMENDATION_RUNTIME,
            "delegation-product", "",
            "What products do you recommend I buy? Show me items with their prices and ratings.",
            Duration.ofSeconds(15), Duration.ZERO),

    /**
     * A request for help should reach the Troubleshooting agent. Like the personalization and
     * product checks in every mechanical way -- a window opening at the invocation, and no
     * session suffix.
     *
     * <p>
     * The query names a device, a fault and warranty cover, which is what the Troubleshooting
     * agent is advertised to answer: {@code findTroubleshootingGuidance} offers technical
     * documentation, troubleshooting guides, FAQs and warranty information, both in its own
     * tool description and in the supervisor's system prompt. The product is one the
     * Knowledge Base actually carries -- ZenSound Wireless Headphones, issue HD001, whose
     * listed problems begin with Bluetooth connection issues.
     *
     * <p>
     * It used to ask {@code "I need help with my account. How do I reset my password?"}, which
     * this check failed on deterministically. That is an account question, and the Knowledge
     * Base holds nothing about passwords, logins or accounts -- it is entirely device
     * documentation. The supervisor answered it directly instead of delegating, which is the
     * correct call: it declined to hand the work to an agent that could not have answered.
     * The check was asserting model routing that the deployment never promised, so the query
     * was moved inside the agent's advertised scope rather than the supervisor changed.
     *
     * <p>
     * What this asserts is still only that the delegation happened, not that the answer was
     * any good: whether the Knowledge Base retrieval finds HD001 is a separate question from
     * whether the supervisor handed the work over.
     */
    TROUBLESHOOTING("Troubleshooting", "troubleshooting", StackOutput.TROUBLESHOOTING_RUNTIME,
            "delegation-troubleshooting", "",
            "My ZenSound Wireless Headphones keep dropping their Bluetooth connection. "
                    + "What troubleshooting steps and warranty cover apply?",
            Duration.ofSeconds(15), Duration.ZERO),

    /**
     * A request to look at a web page should reach the Browser agent. It has no script under
     * {@code tests/integration/03_supervisor} to be ported from -- the browser agent postdates
     * them -- so it follows the three later ones rather than the order script: a window opening
     * at the invocation, and no session suffix.
     *
     * <p>
     * The query names a web address outright, which is what {@code captureWebPage} is
     * advertised for in both its own tool description and the supervisor's system prompt: "use
     * this whenever the customer names a web address or asks what a page looks like". The page
     * is the one the browser sub-agent's own check opens, so a failure here is about routing
     * rather than about a page that turned out to be unreachable.
     *
     * <p>
     * As with the other four, what this asserts is only that the handover happened. Whether the
     * managed browser reached the page, and whether a screenshot came back with the answer, is
     * what {@code --verify-browser} asks.
     */
    BROWSER("Browser", "browser", StackOutput.BROWSER_RUNTIME, "delegation-browser", "",
            "Open https://aws.amazon.com/bedrock/agentcore/ and tell me what the page shows",
            Duration.ofSeconds(15), Duration.ZERO);

    private final String label;

    private final String targetRuntimeName;

    private final StackOutput subAgentRuntime;

    private final String sessionPrefix;

    private final String sessionSuffix;

    private final String query;

    private final Duration logPropagationPause;

    private final Duration logWindowBuffer;

    ExpectedDelegation(String label, String targetRuntimeName, StackOutput subAgentRuntime, String sessionPrefix,
            String sessionSuffix, String query, Duration logPropagationPause, Duration logWindowBuffer) {
        this.label = label;
        this.targetRuntimeName = targetRuntimeName;
        this.subAgentRuntime = subAgentRuntime;
        this.sessionPrefix = sessionPrefix;
        this.sessionSuffix = sessionSuffix;
        this.query = query;
        this.logPropagationPause = logPropagationPause;
        this.logWindowBuffer = logWindowBuffer;
    }

    /** @return how the check names the target agent in its output and its issues */
    public String label() {
        return label;
    }

    /**
     * @return the short name the tool names looked for in the logs are built from, which is
     * what the script passes as {@code target_runtime_name}
     */
    public String targetRuntimeName() {
        return targetRuntimeName;
    }

    /**
     * @return the harvested configuration field holding the sub-agent's own runtime ARN. The
     * delegation checks never invoke it -- they read the supervisor's logs -- but the
     * supervisor names this runtime when it hands the work over, so the name taken from this
     * ARN is what those logs are searched for. The context propagation check reads the
     * sub-agent's own logs, and this is what names whose
     */
    public StackOutput subAgentRuntime() {
        return subAgentRuntime;
    }

    /** @return what the session ids this check opens are named after */
    public String sessionPrefix() {
        return sessionPrefix;
    }

    /**
     * @return what this script puts after the unique part of its session id, empty when it puts
     * nothing. Only the order script has one, and it is a trailing {@code -session} that says
     * nothing the rest of the name does not
     */
    public String sessionSuffix() {
        return sessionSuffix;
    }

    /** @return what to ask the supervisor, chosen to make it delegate to this agent */
    public String query() {
        return query;
    }

    /** @return how long this script sleeps before reading CloudWatch */
    public Duration logPropagationPause() {
        return logPropagationPause;
    }

    /**
     * @return how far before the invocation the log window starts. The script calls it a
     * "buffer to catch all logs", and it is the one place these scripts are more generous than
     * the sub-agent ones, which read from the moment they invoked
     */
    public Duration logWindowBuffer() {
        return logWindowBuffer;
    }
}
