package com.amazonaws.guidance.customersupport.frontend.memory;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeBedrockAgentCoreControlClient;
import com.amazonaws.guidance.customersupport.frontend.testsupport.TestDeploymentOutputs;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.AccessDeniedException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ResourceNotFoundException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Covers asking the memory resource which strategies it has.
 *
 * <p>
 * Discovered rather than declared, for the same reason the supervisor turns on
 * {@code auto-discovery} instead of listing strategy ids: the ids are AgentCore's to generate
 * and the namespaces are the CDK stack's to name. A strategy added to the stack has to reach
 * the panel without a change here.
 */
class MemoryStrategiesTest {

    private static final String MEMORY_ID = "customer_support_memory-7mDHqADj01";

    private static final DeploymentOutputs OUTPUTS = TestDeploymentOutputs.withMemory(MEMORY_ID);

    private final FakeBedrockAgentCoreControlClient control = new FakeBedrockAgentCoreControlClient();

    private final MemoryStrategies strategies = new MemoryStrategies(control, OUTPUTS);

    @Test
    void readsWhatTheMemoryResourceDeclares() {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        assertThat(strategies.declared()).singleElement().satisfies(strategy -> {
            assertThat(strategy.name()).isEqualTo("FactExtractor");
            assertThat(strategy.type()).isEqualTo("SEMANTIC");
            assertThat(strategy.namespaces()).containsExactly("/facts/{actorId}");
        });
    }

    @Test
    void asksTheMemoryItWasDeployedAgainst() {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        strategies.declared();

        assertThat(control.lastRequest().memoryId()).isEqualTo(MEMORY_ID);
    }

    /**
     * The strategies are a property of the deployment, not of the request. Asking on every
     * panel open would spend a control plane call to be told the same thing each time.
     */
    @Test
    void asksOnlyOnceHoweverOftenItIsRead() {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        strategies.declared();
        strategies.declared();

        assertThat(control.requestCount()).isEqualTo(1);
    }

    /**
     * The state the design exists to distinguish. An empty panel and a broken one look
     * identical to whoever is watching the demonstration, so a memory that cannot be read is
     * reported as such rather than as a customer nothing is remembered about.
     */
    @Test
    void reportsAMemoryTheDeploymentDoesNotHave() {
        var unconfigured = new MemoryStrategies(control, TestDeploymentOutputs.withoutMemory());

        assertThatThrownBy(unconfigured::declared).isInstanceOf(MemoryUnavailableException.class)
                .hasMessageContaining("memoryId");
    }

    @Test
    void reportsAMemoryThatIsNotThere() {
        control.failingWith(ResourceNotFoundException.builder().message("Memory not found").build());

        assertThatThrownBy(strategies::declared).isInstanceOf(MemoryUnavailableException.class)
                .hasMessageContaining("Memory not found");
    }

    /**
     * The likeliest failure in practice: the panel needs {@code bedrock-agentcore:GetMemory},
     * which nothing else in this application has ever needed.
     */
    @Test
    void reportsCredentialsThatMayNotReadTheMemory() {
        control.failingWith(AccessDeniedException.builder().message("not authorized to perform: GetMemory").build());

        assertThatThrownBy(strategies::declared).isInstanceOf(MemoryUnavailableException.class)
                .hasMessageContaining("GetMemory");
    }

    /**
     * The failure a local run actually hits first, and the one that escapes a catch written for
     * service exceptions: no credentials at all is raised by the SDK before any request is made,
     * so it is an {@code SdkClientException} rather than a {@code BedrockAgentCoreControlException}.
     * Letting it through would answer the panel with a 500 and no reason -- the one shape the
     * design exists to avoid.
     */
    @Test
    void reportsHavingNoCredentialsAtAll() {
        control.failingWith(SdkClientException.builder()
                .message("Unable to load credentials from any of the providers in the chain")
                .build());

        assertThatThrownBy(strategies::declared).isInstanceOf(MemoryUnavailableException.class)
                .hasMessageContaining("credentials");
    }

    /**
     * A failure must not be cached as though it were an answer. The commonest cause is a
     * missing permission, and fixing that should not require restarting the application.
     */
    @Test
    void retriesAfterAFailureRatherThanRememberingIt() {
        control.failingWith(AccessDeniedException.builder().message("not authorized").build());
        assertThatThrownBy(strategies::declared).isInstanceOf(MemoryUnavailableException.class);

        control.succeeding().declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        assertThat(strategies.declared()).hasSize(1);
    }

}
