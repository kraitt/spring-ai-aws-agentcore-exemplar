package com.amazonaws.guidance.customersupport.supervisor.agent;

import com.amazonaws.guidance.customersupport.supervisor.tools.ScreenshotRelay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springaicommunity.agentcore.controller.AgentCoreInvocationsController;
import org.springaicommunity.agentcore.service.AgentCoreMethodInvoker;
import org.springaicommunity.agentcore.service.AgentCoreMethodRegistry;
import org.springaicommunity.agentcore.service.AgentCoreMethodScanner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives the endpoint through MockMvc so the streaming really goes through Spring's return
 * value handling -- which is the part that a plain unit test would not exercise, and the part
 * the whole design turns on.
 *
 * <p>
 * The controller under test is the runtime starter's, assembled here exactly as the starter's
 * auto-configuration assembles it, with {@link SupervisorInvocations} registered through the
 * starter's own scanner. That is deliberate: the starter's handler is declared to return
 * {@code Object}, and whether a {@code Flux} handed back through it streams or is serialised as
 * an object is a property of Spring MVC rather than of any code in this repository. Nothing in
 * {@code SupervisorInvocations} would fail if that changed, so it is pinned here.
 */
class SupervisorInvocationsTest {

    private SupervisorAgent agent;

    private final ScreenshotRelay relay = new ScreenshotRelay();

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        agent = mock(SupervisorAgent.class);
        when(agent.stream(any(), any())).thenReturn(Flux.just("here ", "you go"));

        var invocations = new SupervisorInvocations(agent, new ConverseEventStream(new ObjectMapper()), relay);
        var registry = new AgentCoreMethodRegistry();
        // The starter's own BeanPostProcessor, so the test fails if @AgentCoreInvocation is
        // ever dropped from the method or moved somewhere the scanner does not look.
        new AgentCoreMethodScanner(registry).postProcessAfterInitialization(invocations, "supervisorInvocations");
        var invoker = new AgentCoreMethodInvoker(new com.fasterxml.jackson.databind.ObjectMapper(), registry);
        mockMvc = MockMvcBuilders.standaloneSetup(new AgentCoreInvocationsController(invoker)).build();
    }

    /** @return a prompt, asking for the stream the way the frontend and the test client do */
    private static MockHttpServletRequestBuilder prompt() {
        return post("/invocations").contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("{\"prompt\":\"where is my order\"}");
    }

    /** @return the whole streamed body for a prompt, after the async dispatch has completed */
    private String invoke() throws Exception {
        var started = mockMvc.perform(prompt().header(AgentCoreHeaders.SESSION_ID, "session-1"))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    @Test
    void answersAsAnEventStream() throws Exception {
        var started = mockMvc.perform(prompt()).andExpect(request().asyncStarted()).andReturn();

        mockMvc.perform(asyncDispatch(started))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));
    }

    /**
     * The starter maps {@code /invocations} with JSON, the event stream and octet-stream all
     * offered in {@code produces}, so what a caller gets is content-negotiated rather than
     * fixed. A caller that expresses no preference has to be served the stream -- picking the
     * JSON branch instead would answer 200 with an empty body and no error anywhere.
     */
    @Test
    void streamsForACallerThatAsksForNoParticularMediaType() throws Exception {
        var started = mockMvc.perform(post("/invocations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"where is my order\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(started))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));
    }

    @Test
    void streamsTheAgentsDeltasAsConverseFrames() throws Exception {
        assertThat(invoke()).contains("\"messageStart\"")
                .contains("\"delta\":{\"text\":\"here \"}")
                .contains("\"delta\":{\"text\":\"you go\"}")
                .contains("\"messageStop\"");
    }

    /**
     * Spring writes {@code data:} with no trailing space. Pinned because the test client's
     * parser has to match what is actually sent.
     */
    @Test
    void prefixesEveryFrameAsAServerSentEvent() throws Exception {
        assertThat(invoke()).contains("data:{\"event\":{\"messageStart\"");
    }

    @Test
    void passesThePromptAndTheInboundHeadersToTheAgent() throws Exception {
        invoke();

        verify(agent).stream(argThat(request -> "where is my order".equals(request.get("prompt"))),
                argThat(context -> "session-1".equals(context.getHeader(AgentCoreHeaders.SESSION_ID))));
    }

    /**
     * Pins the reason {@link SupervisorInvocations} calls {@code agent.stream(...)} directly
     * rather than deferring it into the returned {@code Flux}: a request the agent cannot serve
     * at all has to fail before the response opens, not as a frame on an already-started
     * stream. Because the call happens inline, the failure surfaces here as {@code perform(...)}
     * itself throwing -- dispatch never reaches the point where it could report
     * {@code asyncStarted()} at all. A {@code Flux.defer} around that call would instead let
     * dispatch start normally and move the failure onto the stream, which is exactly what this
     * test would catch.
     */
    @Test
    void failsBeforeTheStreamStartsWhenTheAgentRejectsTheRequest() {
        when(agent.stream(any(), any())).thenThrow(new IllegalArgumentException("prompt is required"));

        assertThatThrownBy(() -> mockMvc.perform(post("/invocations").contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("{}")))
                .hasCauseInstanceOf(IllegalArgumentException.class)
                .cause().hasMessage("prompt is required");
    }

}
