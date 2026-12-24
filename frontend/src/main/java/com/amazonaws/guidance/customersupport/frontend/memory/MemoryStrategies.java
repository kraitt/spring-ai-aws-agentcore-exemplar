package com.amazonaws.guidance.customersupport.frontend.memory;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.BedrockAgentCoreControlException;

import java.util.List;
import java.util.Optional;

/**
 * Asks the memory resource which strategies it has, and remembers the answer.
 *
 * <p>
 * Discovered rather than declared, for the same reason the supervisor turns on
 * {@code agentcore.memory.long-term.auto-discovery} instead of listing strategy ids in its
 * configuration: AgentCore generates the ids and the CDK stack names the namespaces, so both
 * belong to the deployment. A strategy added to the stack reaches this panel without a change
 * here; a copy of {@code /facts/{actorId}} kept in this application would instead go quietly
 * out of date.
 */
@Component
public class MemoryStrategies {

    private final BedrockAgentCoreControlClient control;

    private final Optional<String> memoryId;

    /**
     * Cached after the first successful read. The strategies are a property of the deployment
     * rather than of the request, so asking on every panel open would spend a control plane
     * call to be told the same thing each time.
     */
    private volatile List<DeclaredStrategy> discovered;

    /**
     * The only constructor, deliberately. A second one taking the memory id directly would be
     * convenient for tests and would leave Spring with two candidates and no way to choose
     * between them, which fails on startup rather than at compile time and in no unit test.
     */
    public MemoryStrategies(BedrockAgentCoreControlClient control, DeploymentOutputs outputs) {
        this.control = control;
        this.memoryId = outputs.memoryId();
    }

    /**
     * @return the strategies the memory resource declares
     * @throws MemoryUnavailableException when the deployment has no memory, or the control
     * plane will not describe it. Only a success is cached: the likeliest failure is a missing
     * {@code bedrock-agentcore:GetMemory} permission, and fixing that should not also require
     * restarting the application
     */
    public List<DeclaredStrategy> declared() {
        var cached = this.discovered;
        if (cached != null) {
            return cached;
        }

        var id = memoryId.orElseThrow(() -> new MemoryUnavailableException(
                "The deployment outputs carry no memoryId, so this deployment has no AgentCore Memory to read."));
        try {
            var strategies = control.getMemory(request -> request.memoryId(id))
                    .memory()
                    .strategies()
                    .stream()
                    .map(strategy -> new DeclaredStrategy(strategy.strategyId(), strategy.name(),
                            strategy.typeAsString(), List.copyOf(strategy.namespaces())))
                    .toList();
            this.discovered = strategies;
            return strategies;
        }
        catch (SdkException ex) {
            throw new MemoryUnavailableException("Could not describe memory %s: %s".formatted(id, describe(ex)), ex);
        }
    }

    /**
     * @param ex the exception the SDK raised
     * @return the most specific message available
     * <p>
     * {@link SdkException} rather than the service's own exception type, because the failure a
     * local run hits first is not one the service raised at all: having no credentials is
     * raised before any request is made, as an {@code SdkClientException}. Catching only the
     * service type would let that reach the browser as a 500 with no reason -- the one shape
     * this whole path exists to avoid.
     */
    private static String describe(SdkException ex) {
        if (ex instanceof BedrockAgentCoreControlException service) {
            // The service's own message, which names the denied action on an access failure.
            var details = service.awsErrorDetails();
            if (details != null && details.errorMessage() != null) {
                return details.errorMessage();
            }
        }
        return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
    }

    /**
     * One of the memory resource's strategies.
     *
     * @param strategyId the id AgentCore generated
     * @param name the name the CDK stack gave it, which is what the panel shows
     * @param type the strategy type as the service names it, read as a string so one this SDK
     * version does not know about is reported as the service named it rather than as
     * {@code UNKNOWN_TO_SDK_VERSION}
     * @param namespaces the namespace templates, still carrying their {@code {actorId}} and
     * {@code {sessionId}} placeholders
     */
    public record DeclaredStrategy(String strategyId, String name, String type, List<String> namespaces) {
    }

}
