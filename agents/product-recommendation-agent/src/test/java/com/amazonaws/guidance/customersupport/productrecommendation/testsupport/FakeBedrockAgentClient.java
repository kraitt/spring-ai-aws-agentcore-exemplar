package com.amazonaws.guidance.customersupport.productrecommendation.testsupport;

import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptRequest;
import software.amazon.awssdk.services.bedrockagent.model.GetPromptResponse;
import software.amazon.awssdk.services.bedrockagent.model.PromptTemplateConfiguration;
import software.amazon.awssdk.services.bedrockagent.model.PromptVariant;
import software.amazon.awssdk.services.bedrockagent.model.TextPromptTemplateConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Prompt Management stand-in that answers {@code getPrompt} with variants a test composed, and
 * records every request it was given so tests can assert on which prompt and version the agent
 * asked for.
 */
public class FakeBedrockAgentClient implements BedrockAgentClient {

    private final List<GetPromptRequest> requests = new ArrayList<>();

    private GetPromptResponse response = GetPromptResponse.builder().build();

    private RuntimeException failure;

    /** Answers with a single TEXT variant, which is therefore also the default. */
    public FakeBedrockAgentClient holdingText(String text) {
        return holding(GetPromptResponse.builder()
                .defaultVariant("product-recommendation")
                .variants(textVariant("product-recommendation", text))
                .build());
    }

    /** Answers with the response as composed, for the shapes the happy path does not cover. */
    public FakeBedrockAgentClient holding(GetPromptResponse response) {
        this.response = response;
        return this;
    }

    /** Makes every subsequent read fail with {@code failure}. */
    public FakeBedrockAgentClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** A TEXT variant carrying {@code text}, for composing multi-variant prompts. */
    public static PromptVariant textVariant(String name, String text) {
        return PromptVariant.builder()
                .name(name)
                .templateType("TEXT")
                .templateConfiguration(PromptTemplateConfiguration.builder()
                        .text(TextPromptTemplateConfiguration.builder().text(text).build())
                        .build())
                .build();
    }

    /** @return the reads made so far, in order, including repeats */
    public List<GetPromptRequest> requests() {
        return List.copyOf(requests);
    }

    @Override
    public GetPromptResponse getPrompt(GetPromptRequest request) {
        requests.add(request);
        if (failure != null) {
            throw failure;
        }
        return response;
    }

    @Override
    public String serviceName() {
        return BedrockAgentClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
