package com.amazonaws.guidance.customersupport.testclient;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * The scenarios the harness runs: a prompt each, and how to label it while it streams.
 *
 * <p>
 * Which sub-agent a scenario should reach is deliberately not declared here. The supervisor
 * returns no tool metadata, so a scenario could never be checked against one from the response
 * alone; ./scripts/check-supervisor-delegation.sh establishes the handover from the logs
 * instead.
 *
 * <p>
 * The troubleshooting scenario currently carries the order scenario's prompt. Changing it
 * changes what the supervisor is asked and therefore which sub-agent it should reach for, so it
 * belongs in its own commit rather than being fixed in passing.
 */
public enum AgentScenario {

    PERSONALIZATION("personalization", "Personalization Agent", "🔍",
            "Give me some personalized product recommendations?"),

    ORDER("order", "Order Management Agent", "📦", "What is the status of my recent orders?"),

    PRODUCT("product", "Product Recommendation Agent", "🛍️", "Can you recommend some products for me?"),

    TROUBLESHOOTING("troubleshooting", "Troubleshooting Agent", "🔧", "What is the status of my recent orders?"),

    /**
     * The one scenario whose prompt names a web address, which is what {@code captureWebPage} is
     * advertised for in both its own tool description and the supervisor's system prompt. The
     * prompt is the one {@code --verify-delegation-browser} asks, so a scenario that answers and a
     * delegation check that fails are talking about the same question.
     *
     * <p>
     * It is the slowest scenario by some way: a managed browser session has to be started and a
     * page loaded before the supervisor has anything to answer with. It is also the only one that
     * writes anything besides an event log -- the captured page arrives as a data URL frame, and
     * {@link com.amazonaws.guidance.customersupport.testclient.report.ScreenshotWriter} decodes it
     * to a PNG in the log directory.
     */
    BROWSER("browser", "Browser Agent", "🌐",
            "Open https://aws.amazon.com/bedrock/agentcore/ and tell me what the page shows"),

    MULTI("multi", "Multi-Agent Coordination", "🎯",
            "Can you check if I have any current orders and then provide me a good recommendation for laptop I might like?");

    private final String key;

    private final String displayName;

    private final String emoji;

    private final String prompt;

    AgentScenario(String key, String displayName, String emoji, String prompt) {
        this.key = key;
        this.displayName = displayName;
        this.emoji = emoji;
        this.prompt = prompt;
    }

    public String key() {
        return key;
    }

    public String displayName() {
        return displayName;
    }

    public String emoji() {
        return emoji;
    }

    public String prompt() {
        return prompt;
    }

    /**
     * @param key the value given to {@code --agent=}
     * @return the matching scenario
     * @throws IllegalArgumentException when no scenario carries that key
     */
    public static AgentScenario fromKey(String key) {
        return Arrays.stream(values())
                .filter(scenario -> scenario.key.equals(key))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown agent '%s'. Expected one of: %s, all"
                        .formatted(key, Arrays.stream(values())
                                .map(AgentScenario::key)
                                .collect(Collectors.joining(", ")))));
    }
}
