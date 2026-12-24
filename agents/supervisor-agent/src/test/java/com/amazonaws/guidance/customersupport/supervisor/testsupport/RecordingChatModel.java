package com.amazonaws.guidance.customersupport.supervisor.testsupport;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * A chat model that answers with a canned reply and keeps every prompt it was given.
 *
 * <p>
 * Tests use this rather than mocking {@link org.springframework.ai.chat.client.ChatClient}
 * so the agent runs against the real client — the system prompt is rendered, the
 * advisors run, and the tool context travels the same path it does in production. What
 * reaches the model is then the actual request the agent built.
 */
public class RecordingChatModel implements ChatModel {

    private final List<Prompt> prompts = new ArrayList<>();

    private final Deque<ChatResponse> scripted = new ArrayDeque<>();

    /**
     * What an unscripted call answers with, in the pieces it answers with. Held as a list
     * rather than a string so a streaming test can assert on delta boundaries; a blocking
     * call simply joins them back together.
     */
    private List<String> chunks = List.of("an answer");

    /** Set by {@link #answeringOnDemand}, and null while the canned chunks are in use. */
    private Sinks.Many<String> onDemand;

    /** Registers the assistant content every unscripted call should answer with. */
    public RecordingChatModel answering(String content) {
        this.chunks = List.of(content);
        return this;
    }

    /**
     * Registers content that streams back in more than one piece, as a real model's does.
     * A blocking call still sees the pieces joined, so this is safe for either path.
     * @param chunks the deltas to emit, in order
     */
    public RecordingChatModel answeringInChunks(String... chunks) {
        this.chunks = List.of(chunks);
        return this;
    }

    /**
     * Hands the test the controls: nothing streams until the test pushes a chunk in, and the
     * stream ends when the test completes the sink.
     *
     * <p>
     * This is what makes incremental delivery assertable. {@link #answeringInChunks} builds its
     * flux from a list, so every chunk is ready the moment the caller subscribes and a piece
     * arriving early is indistinguishable from all of them arriving at once. Driving the model
     * by hand shows the difference: a piece the caller receives before the next has been pushed
     * can only have been released incrementally.
     * @return the sink the answer is pushed into, one chunk at a time
     */
    public Sinks.Many<String> answeringOnDemand() {
        this.onDemand = Sinks.many().unicast().onBackpressureBuffer();
        return this.onDemand;
    }

    /** @return the whole answer, for the callers that do not stream */
    private String content() {
        return String.join("", chunks);
    }

    /**
     * Scripts the next call to come back asking for a tool, the way a real model does when it
     * decides to use one. The call after it falls through to the canned content, which is
     * what the tool calling advisor asks for once it has fed the tool result back.
     * @param toolName the tool the model asks for, as Spring AI advertised it
     * @param argumentsJson the arguments object, matching that tool's schema
     */
    public RecordingChatModel thenRequestingTool(String toolName, String argumentsJson) {
        var toolCall = new AssistantMessage.ToolCall("call-" + scripted.size(), "function", toolName, argumentsJson);
        scripted.add(new ChatResponse(
                List.of(new Generation(AssistantMessage.builder().toolCalls(List.of(toolCall)).build()))));
        return this;
    }

    /** @return every prompt the model was called with, in order */
    public List<Prompt> prompts() {
        return List.copyOf(prompts);
    }

    /** @return the only prompt the model was called with */
    public Prompt onlyPrompt() {
        if (prompts.size() != 1) {
            throw new AssertionError("Expected exactly one prompt but captured " + prompts.size());
        }
        return prompts.getFirst();
    }

    /** @return the text of the system message on the only prompt */
    public String onlySystemText() {
        return onlyPrompt().getInstructions()
                .stream()
                .filter(message -> message.getMessageType() == org.springframework.ai.chat.messages.MessageType.SYSTEM)
                .map(Message::getText)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Prompt carried no system message"));
    }

    /** @return the text of the user message on the only prompt */
    public String onlyUserText() {
        return onlyPrompt().getInstructions()
                .stream()
                .filter(message -> message.getMessageType() == org.springframework.ai.chat.messages.MessageType.USER)
                .map(Message::getText)
                .reduce((first, second) -> second)
                .orElseThrow(() -> new AssertionError("Prompt carried no user message"));
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        var next = scripted.poll();
        return next != null ? next : new ChatResponse(List.of(new Generation(new AssistantMessage(content()))));
    }

    /**
     * The streaming counterpart of {@link #call}, which the supervisor now takes.
     * <p>
     * {@link ChatModel} defaults this to throwing, so it has to be overridden for any test that
     * drives the streaming path. A scripted tool call comes back as a single chunk, the way a
     * real model emits one; ordinary content comes back as one chunk per registered piece.
     */
    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        prompts.add(prompt);
        var next = scripted.poll();
        if (next != null) {
            return Flux.just(next);
        }
        Flux<String> content = onDemand != null ? onDemand.asFlux() : Flux.fromIterable(chunks);
        return content.map(chunk -> new ChatResponse(List.of(new Generation(new AssistantMessage(chunk)))));
    }

    /**
     * Tool calling options, as the Bedrock Converse model the application really runs on
     * supplies. {@code ChatClient} seeds each request from here, and its tool calling advisor
     * only runs when what it finds is a {@link ToolCallingChatOptions} — with the plain
     * default a tool call would come back from the model and nothing would execute it.
     */
    @Override
    public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
    }

}
