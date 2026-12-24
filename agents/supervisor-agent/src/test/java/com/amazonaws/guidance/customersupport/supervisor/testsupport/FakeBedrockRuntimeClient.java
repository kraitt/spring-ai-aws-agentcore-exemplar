package com.amazonaws.guidance.customersupport.supervisor.testsupport;

import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailResponse;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailAction;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentSource;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailOutputContent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bedrock stand-in for {@code ApplyGuardrail} that intervenes on registered phrases and
 * records every evaluation, so tests can assert on what was screened as well as on what came
 * back.
 */
public class FakeBedrockRuntimeClient implements BedrockRuntimeClient {

    /** What one evaluation was asked to judge. */
    public record Evaluation(GuardrailContentSource source, String text) {
    }

    private final List<Evaluation> evaluations = new ArrayList<>();

    private final Map<GuardrailContentSource, String> blockedPhrases = new LinkedHashMap<>();

    private String blockedMessage = "blocked by the guardrail";

    private RuntimeException failure;

    /** Makes any content containing {@code phrase} intervene when judged as {@code source}. */
    public FakeBedrockRuntimeClient blocking(GuardrailContentSource source, String phrase) {
        blockedPhrases.put(source, phrase);
        return this;
    }

    /** Sets the message an intervention answers with, standing in for the guardrail's own. */
    public FakeBedrockRuntimeClient answeringBlockedWith(String blockedMessage) {
        this.blockedMessage = blockedMessage;
        return this;
    }

    /** Makes every evaluation fail, as an unreachable or unauthorized guardrail would. */
    public FakeBedrockRuntimeClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** @return every evaluation performed, in order */
    public List<Evaluation> evaluations() {
        return List.copyOf(evaluations);
    }

    @Override
    public ApplyGuardrailResponse applyGuardrail(ApplyGuardrailRequest request) {
        if (failure != null) {
            throw failure;
        }

        String text = request.content().stream().map(block -> block.text().text()).reduce("", String::concat);
        evaluations.add(new Evaluation(request.source(), text));

        String phrase = blockedPhrases.get(request.source());
        if (phrase == null || !text.contains(phrase)) {
            return ApplyGuardrailResponse.builder().action(GuardrailAction.NONE).build();
        }

        return ApplyGuardrailResponse.builder()
                .action(GuardrailAction.GUARDRAIL_INTERVENED)
                .actionReason("matched " + phrase)
                .outputs(GuardrailOutputContent.builder().text(blockedMessage).build())
                .build();
    }

    @Override
    public String serviceName() {
        return BedrockRuntimeClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }
}
