package com.amazonaws.guidance.customersupport.productrecommendation.guardrail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.core.Ordered;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailResponse;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailAction;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentSource;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailOutputContent;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailTextBlock;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Evaluates the Bedrock guardrail on what the customer asked and on what the model answered.
 *
 * <p>
 * Spring AI's Bedrock Converse model has no guardrail plumbing of its own, so the guardrail
 * is applied out of band: {@code ApplyGuardrail} is called with the prompt before the model
 * sees it, and with the answer before the caller does. A guardrail that intervenes replaces
 * the turn with the message the guardrail itself carries, which is the custom blocked
 * message configured in {@code CustomerSupportGuardrail}.
 *
 * <p>
 * Ordered ahead of every other advisor so it sees the customer's own words rather than a
 * prompt that chat memory and tool calling have already rewritten, and so the answer it
 * screens is the finished one rather than an intermediate tool-calling round.
 */
public class GuardrailAdvisor implements CallAdvisor, StreamAdvisor {

    private static final Logger logger = LoggerFactory.getLogger(GuardrailAdvisor.class);

    /**
     * Outermost position in the chain. Lower runs first, and this sits ahead of
     * {@link org.springframework.ai.chat.client.advisor.api.Advisor#DEFAULT_CHAT_MEMORY_PRECEDENCE_ORDER}
     * so the screened prompt is the one the customer actually sent.
     */
    private static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    /** Reported on the blocked turn, so a caller can tell a refusal from a model answer. */
    private static final String FINISH_REASON = "GUARDRAIL_INTERVENED";

    /** Used only if a guardrail intervenes without carrying a message of its own. */
    private static final String FALLBACK_BLOCKED_MESSAGE = "I can't help with that request.";

    private final BedrockRuntimeClient bedrockRuntimeClient;

    private final GuardrailProperties properties;

    public GuardrailAdvisor(BedrockRuntimeClient bedrockRuntimeClient, GuardrailProperties properties) {
        this.bedrockRuntimeClient = Objects.requireNonNull(bedrockRuntimeClient, "bedrockRuntimeClient");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public String getName() {
        return "guardrail";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    /**
     * Screens the prompt, calls the model only if it passed, then screens the answer.
     * @return the model's answer, or the guardrail's message in place of it
     */
    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        Optional<String> blockedPrompt = screen(latestUserText(request), GuardrailContentSource.INPUT);
        if (blockedPrompt.isPresent()) {
            return refusal(blockedPrompt.get(), request.context());
        }

        ChatClientResponse response = chain.nextCall(request);

        return screen(assistantText(response), GuardrailContentSource.OUTPUT)
                .map(message -> refusal(message, response.context()))
                .orElse(response);
    }

    /**
     * The streaming counterpart, which buffers the answer rather than passing deltas through.
     *
     * <p>
     * A blocked answer must never reach the caller, not even as deltas that a later frame
     * retracts, and the guardrail can only judge the answer once it is whole. That costs the
     * incremental delivery the streaming path otherwise gives: the caller waits for the model
     * to finish, then receives the answer in the pieces the model produced it in.
     *
     * <p>
     * Both guardrail calls are blocking, so they are moved off the caller's thread.
     */
    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.defer(() -> {
            Optional<String> blockedPrompt = screen(latestUserText(request), GuardrailContentSource.INPUT);
            if (blockedPrompt.isPresent()) {
                return Flux.just(refusal(blockedPrompt.get(), request.context()));
            }

            return chain.nextStream(request)
                    .collectList()
                    .publishOn(Schedulers.boundedElastic())
                    .flatMapMany(responses -> screen(assistantText(responses), GuardrailContentSource.OUTPUT)
                            .map(message -> Flux.just(refusal(message, request.context())))
                            .orElseGet(() -> Flux.fromIterable(responses)));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Runs one guardrail evaluation.
     * @param text the content to judge, which is skipped when there is none to judge
     * @param source whether {@code text} is the prompt or the answer, which decides the
     * policies the guardrail applies
     * @return the message to answer with when the guardrail intervened, empty when it did not
     * @throws IllegalStateException when the evaluation itself failed. Deliberately fails
     * closed: an unreachable guardrail must not quietly become an unguarded model call.
     */
    private Optional<String> screen(String text, GuardrailContentSource source) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }

        ApplyGuardrailResponse response;
        try {
            response = bedrockRuntimeClient.applyGuardrail(ApplyGuardrailRequest.builder()
                    .guardrailIdentifier(properties.id())
                    .guardrailVersion(properties.version())
                    .source(source)
                    .content(GuardrailContentBlock.builder()
                            .text(GuardrailTextBlock.builder().text(text).build())
                            .build())
                    .build());
        }
        catch (SdkException e) {
            throw new IllegalStateException(
                    "Guardrail " + properties.id() + " could not be evaluated; refusing to run unguarded", e);
        }

        if (response.action() != GuardrailAction.GUARDRAIL_INTERVENED) {
            return Optional.empty();
        }

        logger.warn("Guardrail {} intervened on {} content: {}", properties.id(), source, response.actionReason());
        return Optional.of(blockedMessage(response));
    }

    /** @return the message the guardrail carries, falling back when it carried none */
    private static String blockedMessage(ApplyGuardrailResponse response) {
        return response.outputs()
                .stream()
                .map(GuardrailOutputContent::text)
                .filter(text -> text != null && !text.isBlank())
                .findFirst()
                .orElse(FALLBACK_BLOCKED_MESSAGE);
    }

    /**
     * @return the customer's own words, which is the last user message rather than the whole
     * prompt. The system prompt is written here and the earlier turns were screened when they
     * arrived, so neither is worth paying to judge again.
     */
    private static String latestUserText(ChatClientRequest request) {
        List<Message> messages = request.prompt().getInstructions();
        for (int i = messages.size() - 1; i >= 0; i--) {
            Message message = messages.get(i);
            if (message.getMessageType() == MessageType.USER) {
                return message.getText();
            }
        }
        return null;
    }

    private static String assistantText(ChatClientResponse response) {
        ChatResponse chatResponse = response.chatResponse();
        if (chatResponse == null || chatResponse.getResult() == null) {
            return null;
        }
        return chatResponse.getResult().getOutput().getText();
    }

    /**
     * @return the assembled answer. Tool calling puts intermediate rounds on the stream too,
     * and those carry no assistant text, so they fall out here.
     */
    private static String assistantText(List<ChatClientResponse> responses) {
        StringBuilder assembled = new StringBuilder();
        for (ChatClientResponse response : responses) {
            String text = assistantText(response);
            if (text != null) {
                assembled.append(text);
            }
        }
        return assembled.toString();
    }

    private static ChatClientResponse refusal(String message, Map<String, Object> context) {
        return ChatClientResponse.builder()
                .chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage(message),
                        ChatGenerationMetadata.builder().finishReason(FINISH_REASON).build()))))
                .context(context)
                .build();
    }
}
