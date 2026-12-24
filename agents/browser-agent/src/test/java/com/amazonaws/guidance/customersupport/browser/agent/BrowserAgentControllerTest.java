package com.amazonaws.guidance.customersupport.browser.agent;

import com.amazonaws.guidance.customersupport.browser.prompt.SystemPrompt;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springaicommunity.agentcore.artifacts.ArtifactStore;
import org.springaicommunity.agentcore.artifacts.CaffeineArtifactStoreFactory;
import org.springaicommunity.agentcore.artifacts.GeneratedFile;
import org.springaicommunity.agentcore.browser.BrowserArtifacts;
import org.springaicommunity.agentcore.browser.BrowserOperationException;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.internal.ToolCallReactiveContextHolder;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The browser tool hands the model a sentence about the image it captured and parks the image
 * itself in an artifact store, keyed by the session id it reads from Spring AI's tool call
 * context. Most of what is asserted here is the controller holding up its end of that: setting
 * the session id the tool will look for, and draining what the tool left under it.
 *
 * <p>
 * The stub model stands in for the tool having run, storing exactly what
 * {@code BrowserTools.takeScreenshot} would store, under exactly the key it would read.
 */
class BrowserAgentControllerTest {

    /** Enough bytes to be recognisably a PNG; nothing here decodes one. */
    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G' };

    /** Stands in for the deployed wording, which {@code SpecialistSystemPromptsTest} in the CDK app covers. */
    private static final SystemPrompt SYSTEM_PROMPT = () -> "the deployed instructions";

    private final ChatModel chatModel = mock(ChatModel.class);

    private final ArtifactStore<GeneratedFile> artifactStore =
            new CaffeineArtifactStoreFactory().create("BrowserArtifactStoreTest", 60, 100);

    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

    private BrowserAgentController controller;

    @BeforeEach
    void setUp() {
        // ChatClient reads the model's options on every request and mutates them onto the
        // prompt, so a bare mock returning null is not enough to get through a call.
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        controller = new BrowserAgentController(ChatClient.builder(chatModel), ToolCallbackProvider.from(),
                artifactStore, SYSTEM_PROMPT, meterRegistry);
        ToolCallReactiveContextHolder.clearContext();
    }

    @Test
    void refusesToActWithoutASessionId() {
        var response = controller.chat(Map.of("query", "screenshot https://example.com"), context());

        assertThat(response).containsEntry("response", "Error: session_id is required for browser agent");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void refusesToActWithoutAQuery() {
        var response = controller.chat(Map.of("session_id", "sess-1"), context());

        assertThat(response).containsEntry("response", "Error: query is required for browser agent");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void returnsTheCapturedScreenshotAsADataUrl() {
        givenTheModelScreenshots("https://example.com");

        var response = controller.chat(request(), context());

        assertThat(response).containsEntry("response", "I captured 1 page(s).");
        assertThat(screenshots(response)).singleElement().satisfies(shot -> {
            assertThat(shot.url()).isEqualTo("https://example.com");
            assertThat(shot.width()).isEqualTo(1456);
            assertThat(shot.height()).isEqualTo(819);
            assertThat(shot.dataUrl()).isEqualTo("data:image/png;base64,iVBORw==");
        });
    }

    /**
     * The whole reason the controller sets the tool call context. Left to itself the browser
     * tool falls back to the literal session id {@code default}, which every concurrent
     * request would then share -- one customer's screenshot could be drained into another's
     * response. This asserts the image is found under the session the request named.
     */
    @Test
    void looksForScreenshotsUnderTheSessionTheRequestNamed() {
        givenTheModelScreenshots("https://example.com");

        var response = controller.chat(request(), context());

        assertThat(screenshots(response)).hasSize(1);
        assertThat(artifactStore.hasArtifacts("default")).isFalse();
    }

    @Test
    void returnsEveryScreenshotTakenDuringTheTurn() {
        givenTheModelScreenshots("https://example.com", "https://example.org");

        var response = controller.chat(request(), context());

        assertThat(screenshots(response)).extracting(BrowserAgentController.Screenshot::url)
                .containsExactly("https://example.com", "https://example.org");
    }

    @Test
    void answersWithNoScreenshotsWhenTheModelNeverBrowsed() {
        givenTheModelAnswers("I could not find an address in that request.");

        var response = controller.chat(request(), context());

        assertThat(response).containsEntry("response", "I could not find an address in that request.");
        assertThat(screenshots(response)).isEmpty();
    }

    /**
     * A response larger than the runtime will carry is worse than a response missing an image,
     * because it fails with nothing in it at all. Screenshots are kept in the order they were
     * taken until the next one would take the response over the limit.
     */
    @Test
    void dropsScreenshotsThatWouldTakeTheResponseOverTheLimit() {
        byte[] large = new byte[BrowserAgentController.MAX_RESPONSE_IMAGE_BYTES * 2 / 3];
        givenTheModelStores(store -> {
            store.accept(BrowserArtifacts.screenshot(large, "https://example.com", 1456, 819));
            store.accept(BrowserArtifacts.screenshot(large, "https://example.org", 1456, 819));
        }, "Captured two pages.");

        var response = controller.chat(request(), context());

        assertThat(screenshots(response)).extracting(BrowserAgentController.Screenshot::url)
                .containsExactly("https://example.com");
        assertThat(response.get("response").toString()).contains("Captured two pages.")
                .contains("1 screenshot was too large to return");
    }

    @Test
    void reportsABrowserFailureInsteadOfThrowing() {
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new BrowserOperationException("Browser session failed to start"));

        var response = controller.chat(request(), context());

        assertThat(response.get("response").toString()).startsWith("Unable to complete the browser request: ")
                .contains("Browser session failed to start");
        assertThat(screenshots(response)).isEmpty();
    }

    /**
     * The tool call context is a thread local, and the threads serving invocations are pooled.
     * Leaving a session id behind would have the next request on that thread drain the wrong
     * session, so the controller clears it whichever way the turn ended.
     */
    @Test
    void clearsTheToolCallContextWhenTheTurnFails() {
        when(chatModel.call(any(Prompt.class))).thenThrow(new BrowserOperationException("boom"));

        controller.chat(request(), context());

        assertThat(ToolCallReactiveContextHolder.getContext().hasKey("sessionId")).isFalse();
    }

    @Test
    void sendsTheDeployedPromptAndPassesTheQueryThrough() {
        givenTheModelAnswers("Done.");

        controller.chat(request(), context());

        var prompt = capturePrompt();
        assertThat(prompt.getInstructions().getFirst().getText()).isEqualTo("the deployed instructions");
        assertThat(prompt.getInstructions().getLast().getText()).isEqualTo("screenshot https://example.com");
    }

    @Test
    void countsEveryInvocationItActsOn() {
        givenTheModelAnswers("Done.");

        controller.chat(request(), context());
        controller.chat(request(), context());

        assertThat(meterRegistry.counter("custom.agent.invocations", "agent", "browser-agent").count())
                .isEqualTo(2.0d);
    }

    @Test
    void doesNotCountRequestsItTurnsAway() {
        controller.chat(Map.of("query", "screenshot https://example.com"), context());

        assertThat(meterRegistry.counter("custom.agent.invocations", "agent", "browser-agent").count()).isZero();
    }

    private static Map<String, Object> request() {
        return Map.of("query", "screenshot https://example.com", "customer_id", "cust007", "session_id", "sess-1");
    }

    private void givenTheModelAnswers(String text) {
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }

    private void givenTheModelScreenshots(String... urls) {
        givenTheModelStores(store -> {
            for (String url : urls) {
                store.accept(BrowserArtifacts.screenshot(PNG, url, 1456, 819));
            }
        }, "I captured " + urls.length + " page(s).");
    }

    /**
     * Stands in for the browser tool running mid-turn: whatever the caller hands to
     * {@code store} is filed under the session id the tool would have read from the tool call
     * context, which is what {@code BrowserTools.takeScreenshot} does.
     */
    private void givenTheModelStores(java.util.function.Consumer<java.util.function.Consumer<GeneratedFile>> captures,
            String answer) {
        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            String sessionId =
                    (String) ToolCallReactiveContextHolder.getContext().getOrDefault("sessionId", "default");
            captures.accept(file -> artifactStore.store(sessionId, file));
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
        });
    }

    @SuppressWarnings("unchecked")
    private static List<BrowserAgentController.Screenshot> screenshots(Map<String, Object> response) {
        return (List<BrowserAgentController.Screenshot>) response.get("screenshots");
    }

    private Prompt capturePrompt() {
        var captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        return captor.getValue();
    }

    private static AgentCoreContext context() {
        return new AgentCoreContext(new HttpHeaders());
    }
}
