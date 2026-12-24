package com.amazonaws.guidance.customersupport.supervisor.agent;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers whether the supervisor reads long term memory at all.
 *
 * <p>
 * The memory module registers its retrieval advisors behind a condition on this property and
 * silently registers none when it is unset - the records AgentCore extracts still accumulate,
 * and nothing reads them. That failure looks exactly like a working agent, so the seam between
 * the CDK environment variable and the property the condition reads is checked here rather
 * than left to be noticed in a conversation.
 */
class LongTermMemoryWiringTest {

    /** The property {@code AnyStrategyConfiguredCondition} matches on. */
    private static final String AUTO_DISCOVERY_PROPERTY = "agentcore.memory.long-term.auto-discovery";

    /** Loads {@code application.yaml} the way a started agent would. */
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer());

    /**
     * What a deployed runtime gets. Autodiscovery rather than declared strategy ids, so the
     * agent asks the memory resource which strategies it has instead of carrying a copy of
     * ids and namespaces the CDK stack owns.
     */
    @Test
    void retrievesLongTermMemoryWhenTheStackAsksItTo() {
        runner.withPropertyValues("MEMORY_LONG_TERM_AUTO_DISCOVERY=true").run(context ->
                assertThat(context.getEnvironment().getProperty(AUTO_DISCOVERY_PROPERTY)).isEqualTo("true"));
    }

    /**
     * What a container run outside the stack gets. Autodiscovery reaches the control plane
     * while the context is building, so leaving it on by default would make every local run
     * depend on a memory resource that is not there to be asked about.
     */
    @Test
    void staysOffWhenNothingAsksForIt() {
        runner.run(context ->
                assertThat(context.getEnvironment().getProperty(AUTO_DISCOVERY_PROPERTY)).isEqualTo("false"));
    }
}
