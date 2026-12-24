package com.amazonaws.guidance.customersupport.supervisor.agent;

import com.amazonaws.guidance.customersupport.supervisor.tools.BrowserTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Takes images the model wrote into its own answer back out, before either the customer or the
 * conversation's memory sees them.
 *
 * <p>
 * The model never has a picture to show. {@link BrowserTool} keeps the browser agent's PNG out of
 * the tool result and the stream attaches it beside the answer, so an image written into the text
 * is one the model made up. Nova does exactly that when told a screenshot is being shown: it
 * writes a markdown image whose data URL holds a PNG header it memorised and nothing after it,
 * which the client prints as a line of base64.
 *
 * <p>
 * Memory is why this is an advisor inside the chat memory advisor rather than a filter on the
 * wire. Short term memory keeps the turn's text but not the tool call behind it, so an invented
 * image left in a stored answer teaches the model that a screenshot request is answered by
 * writing one -- and every later request for a screenshot in the session was answered by copying
 * it, without the browser being called at all.
 *
 * <p>
 * Only images whose source is a data URL are taken out. A linked image could be real, and an
 * exclamation mark is just punctuation.
 */
public class InventedImageAdvisor implements StreamAdvisor {

    private static final Logger logger = LoggerFactory.getLogger(InventedImageAdvisor.class);

    /**
     * Inside the chat memory advisor, which is lower and so runs first: memory then stores the
     * answer this advisor has already cleaned, rather than the one the model wrote.
     */
    static final int ORDER = Advisor.DEFAULT_CHAT_MEMORY_PRECEDENCE_ORDER + 100;

    /**
     * A markdown image whose source is a data URL. Matched to the end of the line when the
     * closing parenthesis never comes, so an answer cut off part way through an image does not
     * leave the start of one behind.
     */
    private static final Pattern INVENTED_IMAGE = Pattern.compile("!\\[[^\\]\\n]*]\\(\\s*data:[^)\\n]*(?:\\)|$)");

    @Override
    public String getName() {
        return "invented-image";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    /**
     * Passes the answer through as it streams, holding text back only from the point where an
     * image could begin until the line it is on ends.
     */
    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.defer(() -> {
            // Built inside the defer so each subscription filters against its own held text.
            var filter = new Filter();
            return chain.nextStream(request)
                    .map(response -> {
                        String text = text(response);
                        return text == null ? response : withText(response, filter.accept(text));
                    })
                    .concatWith(Flux.defer(() -> {
                        String rest = filter.flush();
                        return rest.isEmpty() ? Flux.empty()
                                : Flux.just(ChatClientResponse.builder()
                                        .chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage(rest)))))
                                        .context(request.context())
                                        .build());
                    }));
        });
    }

    /**
     * Holds back what might be the start of an invented image until it can be judged.
     *
     * <p>
     * An image never spans a line, so a line is the unit that is judged. Text before the first
     * {@code ![} on a line is released at once, which keeps an ordinary answer streaming delta
     * by delta; only from an image's opening onwards is the rest of the line held.
     *
     * <p>
     * Stateful and single-use, so one instance belongs to one subscription.
     */
    static final class Filter {

        private final StringBuilder held = new StringBuilder();

        /**
         * @param delta the text the model just produced
         * @return as much of the text seen so far as can be released, which may be empty
         */
        String accept(String delta) {
            held.append(delta);
            var released = new StringBuilder();
            int newline;
            while ((newline = held.indexOf("\n")) >= 0) {
                released.append(strip(held.substring(0, newline + 1)));
                held.delete(0, newline + 1);
            }
            int from = imageCouldStartAt(held);
            released.append(held, 0, from);
            held.delete(0, from);
            return released.toString();
        }

        /** @return whatever was still held when the answer ended, with any invented image taken out */
        String flush() {
            String rest = strip(held.toString());
            held.setLength(0);
            return rest;
        }

        /**
         * @return where the text has to be held from: the first {@code ![}, or an {@code !} that
         * ends it and might be followed by one; the text's length when neither appears
         */
        private static int imageCouldStartAt(CharSequence text) {
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == '!' && (i == text.length() - 1 || text.charAt(i + 1) == '[')) {
                    return i;
                }
            }
            return text.length();
        }

        /**
         * @param line one line, or the last part of the answer
         * @return the line with every invented image taken out, or nothing at all when an
         * invented image was the whole of it, so it does not leave an empty line behind
         */
        private static String strip(String line) {
            var matcher = INVENTED_IMAGE.matcher(line);
            if (!matcher.find()) {
                return line;
            }
            logger.warn("Took an image the model made up out of its answer");
            String stripped = matcher.replaceAll("");
            return stripped.isBlank() ? "" : stripped;
        }
    }

    private static String text(ChatClientResponse response) {
        ChatResponse chatResponse = response.chatResponse();
        if (chatResponse == null || chatResponse.getResult() == null) {
            return null;
        }
        return chatResponse.getResult().getOutput().getText();
    }

    /**
     * @return the response with its text replaced and everything else it carried -- tool calls,
     * metadata, finish reason -- kept
     */
    private static ChatClientResponse withText(ChatClientResponse response, String text) {
        ChatResponse chatResponse = response.chatResponse();
        Generation result = chatResponse.getResult();
        AssistantMessage output = result.getOutput();
        if (text.equals(output.getText())) {
            return response;
        }
        AssistantMessage replaced = AssistantMessage.builder()
                .content(text)
                .properties(output.getMetadata())
                .toolCalls(output.getToolCalls())
                .media(output.getMedia())
                .build();
        return response.mutate()
                .chatResponse(new ChatResponse(List.of(new Generation(replaced, result.getMetadata())),
                        chatResponse.getMetadata()))
                .build();
    }
}
