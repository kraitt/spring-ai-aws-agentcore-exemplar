package com.amazonaws.guidance.customersupport.browser.agent;

import com.amazonaws.guidance.customersupport.browser.prompt.SystemPrompt;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;
import org.springaicommunity.agentcore.artifacts.ArtifactStore;
import org.springaicommunity.agentcore.artifacts.GeneratedFile;
import org.springaicommunity.agentcore.artifacts.SessionConstants;
import org.springaicommunity.agentcore.browser.BrowserArtifacts;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.model.tool.internal.ToolCallReactiveContextHolder;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.web.bind.annotation.RestController;
import reactor.util.context.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Opens a web address in an AgentCore Browser session and answers with a picture of it.
 *
 * <p>
 * The model is given the browser tools and decides for itself which address to open and when
 * to capture it, but the image never passes through the conversation: the tool answers the
 * model with a sentence describing what it captured and files the PNG in an artifact store,
 * keyed by session. This controller sets that session id on the way in and drains the store on
 * the way out, so the caller gets the image back inline rather than a description of one.
 *
 * <p>
 * The agent holds no memory. A request carries the address to visit, so unlike the
 * troubleshooting agent there is no earlier turn worth surviving the invocation.
 */
@RestController
public class BrowserAgentController {

    private static final Logger logger = LoggerFactory.getLogger(BrowserAgentController.class);

    /**
     * How many bytes of captured image one response may carry, measured before base64 expands
     * them by a third.
     *
     * <p>
     * A response too large for the runtime to carry fails with nothing in it at all, which is
     * a worse answer than one missing an image, so screenshots are dropped rather than risking
     * that. Sized for several full-viewport pages: a 1456x819 capture is typically a few
     * hundred kilobytes.
     */
    static final int MAX_RESPONSE_IMAGE_BYTES = 4 * 1024 * 1024;

    private static final String MISSING_SESSION_ERROR = "Error: session_id is required for browser agent";

    private static final String MISSING_QUERY_ERROR = "Error: query is required for browser agent";

    /** Prefix on every failure this agent returns, so a caller's model sees one shape. */
    private static final String FAILURE_PREFIX = "Unable to complete the browser request: ";

    private final ChatClient chatClient;

    private final ArtifactStore<GeneratedFile> artifactStore;

    private final SystemPrompt systemPrompt;

    private final Counter invocationCounter;

    public BrowserAgentController(ChatClient.Builder chatClientBuilder, ToolCallbackProvider browserTools,
            ArtifactStore<GeneratedFile> browserArtifactStore, SystemPrompt systemPrompt,
            MeterRegistry meterRegistry) {
        // Set on the builder rather than per request: unlike the gateway-backed agents, these
        // tools are the same for every caller and need no bearer token to open.
        this.chatClient = chatClientBuilder.defaultToolCallbacks(browserTools).build();
        this.artifactStore = browserArtifactStore;
        this.systemPrompt = systemPrompt;
        this.invocationCounter = Counter.builder("custom.agent.invocations")
                .description("Number of agent invocations")
                .tag("agent", "browser-agent")
                .register(meterRegistry);
    }

    /**
     * Looks up whatever address the request names and answers with a picture of it.
     * <p>
     * Failures are returned rather than thrown. The caller is a model deciding what to say
     * next, and a message it can read beats a stack trace it cannot.
     * @param request the caller's payload: {@code query} and {@code session_id}
     * @param context the inbound AgentCore request, unused here - this agent authenticates to
     * nothing on the caller's behalf, because the browser session runs as the runtime's own
     * execution role
     * @return {@code response} holding the answer and {@code screenshots} holding the images
     * captured while producing it, which may be empty
     */
    @AgentCoreInvocation
    public Map<String, Object> chat(Map<String, Object> request, AgentCoreContext context) {
        String query = text(request.get("query"));
        String sessionId = text(request.get("session_id"));

        logger.info("BrowserAgent starting in session {}", sessionId);

        if (sessionId.isBlank()) {
            logger.error("Request carried no session_id; captured screenshots cannot be partitioned");
            return failure(MISSING_SESSION_ERROR);
        }
        if (query.isBlank()) {
            logger.error("Request carried no query; there is no address to look up");
            return failure(MISSING_QUERY_ERROR);
        }

        this.invocationCounter.increment();

        // What the browser tool reads to decide where to file the image it captures. Left
        // unset it falls back to the literal "default", which every concurrent request would
        // share -- so one caller's screenshot could be drained into another's response.
        ToolCallReactiveContextHolder.setContext(Context.of(SessionConstants.SESSION_ID_KEY, sessionId));
        try {
            String answer = this.chatClient.prompt()
                    .system(this.systemPrompt.text())
                    .user(query)
                    .call()
                    .content();
            return respond(answer != null ? answer : "", this.artifactStore.retrieve(sessionId));
        }
        catch (RuntimeException ex) {
            logger.error("Could not complete the browser request", ex);
            // Anything the turn captured before it failed is unreachable now, and leaving it
            // behind would attach it to whatever this session does next.
            this.artifactStore.clear(sessionId);
            return failure(FAILURE_PREFIX + ex.getMessage());
        }
        finally {
            // The threads serving invocations are pooled, so a session id left behind here
            // would have the next request on this thread drain the wrong session.
            ToolCallReactiveContextHolder.clearContext();
        }
    }

    /**
     * One captured page, as the caller receives it. The image travels inline as a data URL,
     * which is what lets a caller render it without reaching for a bucket or a signed URL.
     */
    public record Screenshot(@JsonProperty("url") String url, @JsonProperty("width") Integer width,
            @JsonProperty("height") Integer height, @JsonProperty("data_url") String dataUrl) {
    }

    /**
     * Builds the answer, keeping screenshots in the order they were taken until one would take
     * the response over {@link #MAX_RESPONSE_IMAGE_BYTES}.
     * <p>
     * A dropped image is reported in the text rather than silently omitted, so the caller can
     * tell an agent that captured nothing from one that captured too much.
     */
    private static Map<String, Object> respond(String answer, List<GeneratedFile> retrieved) {
        // The store answers with null rather than an empty list for a session it has never
        // been given anything for, which is every turn where the model chose not to browse.
        List<GeneratedFile> captured = retrieved != null ? retrieved : List.of();
        var screenshots = new ArrayList<Screenshot>(captured.size());
        int budget = MAX_RESPONSE_IMAGE_BYTES;
        int dropped = 0;

        for (GeneratedFile file : captured) {
            if (file.size() > budget) {
                dropped++;
                continue;
            }
            budget -= file.size();
            screenshots.add(new Screenshot(BrowserArtifacts.url(file).orElse(null),
                    BrowserArtifacts.width(file).orElse(null), BrowserArtifacts.height(file).orElse(null),
                    file.toDataUrl()));
        }

        if (dropped > 0) {
            logger.warn("Dropped {} of {} screenshots; the response would have exceeded {} bytes of image", dropped,
                    captured.size(), MAX_RESPONSE_IMAGE_BYTES);
        }
        return Map.of("response", answer + omissionNote(dropped), "screenshots", List.copyOf(screenshots));
    }

    private static String omissionNote(int dropped) {
        if (dropped == 0) {
            return "";
        }
        if (dropped == 1) {
            return "\n\n[1 screenshot was too large to return within the response size limit.]";
        }
        return "\n\n[%d screenshots were too large to return within the response size limit.]".formatted(dropped);
    }

    private static Map<String, Object> failure(String message) {
        return Map.of("response", message, "screenshots", List.of());
    }

    private static String text(Object value) {
        return value != null ? String.valueOf(value) : "";
    }
}
