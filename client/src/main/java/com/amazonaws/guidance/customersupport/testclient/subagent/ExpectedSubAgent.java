package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;

import java.time.Duration;
import java.util.List;

/**
 * A sub-agent the harness can check, what its own script asks it, and the ways that script
 * differs from its siblings.
 *
 * <p>
 * One constant per script under {@code tests/integration/02_sub_agents}. The queries are
 * copied from each, since what a query provokes the agent into doing is the whole point of the
 * log evidence the second test looks for.
 *
 * <p>
 * The scripts are near-copies of each other that have drifted, and every column after
 * {@code toolQuery} is somewhere they disagree: how long to wait for logs, how long an answer
 * has to be, what a log line has to say for a tool to count as used, and what counts as
 * something that should never have been logged. None of the differences looks deliberate, but
 * each script's pass or fail is what this harness reproduces, so they are recorded here per
 * agent rather than smoothed over. Making every agent face the same assertions is a behaviour
 * change -- some checks would start failing where their script passes -- and belongs in its own
 * commit.
 *
 * <p>
 * The one difference not recorded here is the HTTP timeout: the product recommendation script
 * allows 120 seconds where the others take the helper's default of 60, and this harness gives
 * every agent the 120 its {@code RestClient} is built with. An agent answering after a minute
 * therefore passes here and fails two of the three scripts, which is a difference in patience
 * rather than in what is being checked.
 */
public enum ExpectedSubAgent {

    /** Waits 10 seconds for logs, requires no particular length, and treats a bare "key" as a leak. */
    ORDER_MANAGEMENT("Order Management", StackOutput.ORDER_MANAGEMENT_RUNTIME, "order", "Show me my recent orders",
            "Check my order status and inventory availability", Duration.ofSeconds(10), 0, List.of("invoke", "call"),
            List.of("bearer ", "password", "secret", "key")),

    /** Waits 10 seconds, requires an answer longer than 10 characters, and never looks for a leak. */
    PERSONALIZATION("Personalization", StackOutput.PERSONALIZATION_RUNTIME, "personalization",
            "What products would you recommend based on my browsing history?",
            "What are my preferences and recent browsing history?", Duration.ofSeconds(10), 10,
            List.of("invoke", "call"), List.of()),

    /** Waits 20 seconds, requires no particular length, and looks for a leak without the "key" false alarms. */
    PRODUCT_RECOMMENDATION("Product Recommendation", StackOutput.PRODUCT_RECOMMENDATION_RUNTIME, "product",
            "What products do you recommend for me?", "Show me organic and sponsored product recommendations",
            Duration.ofSeconds(20), 0, List.of("invoke", "call"), List.of("bearer ", "password", "secret")),

    /**
     * Waits 10 seconds, requires no particular length, treats a bare "key" as a leak as the order management
     * script does, and is the only one that also accepts a knowledge base query as evidence of a tool being
     * used -- its Gateway target is the troubleshooting Knowledge Base rather than a set of Lambdas.
     */
    TROUBLESHOOTING("Troubleshooting", StackOutput.TROUBLESHOOTING_RUNTIME, "troubleshooting",
            "How do I track my order?", "I need help troubleshooting my order issue", Duration.ofSeconds(10), 0,
            List.of("invoke", "call", "kb-query"), List.of("bearer ", "password", "secret", "key")),

    /**
     * The one agent here with no script behind it, and no Gateway either -- its tools are the
     * AgentCore Browser built-in, so the second test's "Gateway Tool Usage" heading is a
     * misnomer for it. Waits 20 seconds because a browser session has to be started and a page
     * loaded before anything is logged, requires an answer longer than 10 characters, and takes
     * the product recommendation leak patterns rather than the order management ones, so a page
     * mentioning "key" is not read as a leak.
     *
     * <p>
     * {@code screenshot} is in its tool patterns because that is what its tool lines say: the
     * browser module logs {@code takeScreenshot: <url>} under a logger named
     * {@code BrowserTools}, and it is the logger name that supplies the "tool" the second test
     * looks for alongside it.
     */
    BROWSER("Browser", StackOutput.BROWSER_RUNTIME, "browser",
            "Take a screenshot of https://aws.amazon.com/bedrock/agentcore/",
            "Open https://aws.amazon.com/bedrock/ and show me what the page looks like", Duration.ofSeconds(20), 10,
            List.of("invoke", "call", "screenshot"), List.of("bearer ", "password", "secret"));

    private final String label;

    private final StackOutput output;

    private final String sessionPrefix;

    private final String invocationQuery;

    private final String toolQuery;

    private final Duration logPropagationPause;

    private final int minimumResponseLength;

    private final List<String> toolActionPatterns;

    private final List<String> sensitivePatterns;

    ExpectedSubAgent(String label, StackOutput output, String sessionPrefix, String invocationQuery, String toolQuery,
            Duration logPropagationPause, int minimumResponseLength, List<String> toolActionPatterns,
            List<String> sensitivePatterns) {
        this.label = label;
        this.output = output;
        this.sessionPrefix = sessionPrefix;
        this.invocationQuery = invocationQuery;
        this.toolQuery = toolQuery;
        this.logPropagationPause = logPropagationPause;
        this.minimumResponseLength = minimumResponseLength;
        this.toolActionPatterns = List.copyOf(toolActionPatterns);
        this.sensitivePatterns = List.copyOf(sensitivePatterns);
    }

    /** @return how the check names this agent in its output and its issues */
    public String label() {
        return label;
    }

    /** @return the harvested configuration field holding this agent's runtime ARN */
    public StackOutput output() {
        return output;
    }

    /** @return what the session ids this agent's tests open are named after */
    public String sessionPrefix() {
        return sessionPrefix;
    }

    /** @return the query the first test asks, which any healthy agent can answer */
    public String invocationQuery() {
        return invocationQuery;
    }

    /** @return the query the second test asks, chosen to make the agent reach for its tools */
    public String toolQuery() {
        return toolQuery;
    }

    /** @return how long this agent's script sleeps before reading CloudWatch */
    public Duration logPropagationPause() {
        return logPropagationPause;
    }

    /**
     * @return how long an answer this agent's first test insists on, 0 when it does not look.
     * The bound is exclusive, as the script's {@code len(response_text) > 10} is
     */
    public int minimumResponseLength() {
        return minimumResponseLength;
    }

    /**
     * @return what a log line has to say alongside "tool" for this agent's second test to count
     * a tool as used. Only the troubleshooting script differs, accepting a knowledge base query
     * as well as the invoke and call the others look for
     */
    public List<String> toolActionPatterns() {
        return toolActionPatterns;
    }

    /**
     * @return what this agent's second test treats as something that should never have been
     * logged, empty when it does not look at all. An empty list is why the personalization
     * check neither prints the line nor fails on one
     */
    public List<String> sensitivePatterns() {
        return sensitivePatterns;
    }

    /** @return whether this agent's second test fails on finding sensitive data in the logs */
    public boolean checksSensitiveData() {
        return !sensitivePatterns.isEmpty();
    }
}
