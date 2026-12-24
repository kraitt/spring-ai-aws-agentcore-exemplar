package com.amazonaws.guidance.customersupport.frontend.testsupport;

import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetMemoryRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetMemoryResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.Memory;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.MemoryStrategy;

import java.util.ArrayList;
import java.util.List;

/**
 * Control plane stand-in for {@code GetMemory}. It records the requests it was handed so tests
 * can assert on which memory was asked about and how often, and answers with whatever
 * strategies the test declared.
 */
public class FakeBedrockAgentCoreControlClient implements BedrockAgentCoreControlClient {

    private final List<GetMemoryRequest> requests = new ArrayList<>();

    private final List<MemoryStrategy> strategies = new ArrayList<>();

    private RuntimeException failure;

    /**
     * Adds a strategy to the memory this stands in for.
     * @param strategyId the id AgentCore generated
     * @param name the name the CDK stack gave it
     * @param type the strategy type, as the service names it
     * @param namespaces the namespace templates, still carrying their placeholders
     */
    public FakeBedrockAgentCoreControlClient declaring(String strategyId, String name, String type,
            List<String> namespaces) {
        strategies.add(MemoryStrategy.builder()
                .strategyId(strategyId)
                .name(name)
                .type(type)
                .namespaces(namespaces)
                .build());
        return this;
    }

    /** Makes every subsequent call fail with {@code failure}. */
    public FakeBedrockAgentCoreControlClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** Stops the failure registered by {@link #failingWith}, so a retry can succeed. */
    public FakeBedrockAgentCoreControlClient succeeding() {
        this.failure = null;
        return this;
    }

    /** @return the last request the control plane was called with */
    public GetMemoryRequest lastRequest() {
        return requests.getLast();
    }

    /** @return how many times the control plane was called */
    public int requestCount() {
        return requests.size();
    }

    @Override
    public GetMemoryResponse getMemory(GetMemoryRequest request) {
        requests.add(request);
        if (failure != null) {
            throw failure;
        }
        return GetMemoryResponse.builder()
                .memory(Memory.builder().id(request.memoryId()).strategies(strategies).build())
                .build();
    }

    @Override
    public String serviceName() {
        return BedrockAgentCoreControlClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
