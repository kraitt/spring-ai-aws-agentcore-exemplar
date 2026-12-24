package com.amazonaws.guidance.customersupport.supervisor.agent;

import com.amazonaws.guidance.customersupport.supervisor.tools.ScreenshotRelay;
import org.springaicommunity.agentcore.annotation.AgentCoreInvocation;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * The supervisor's AgentCore entry point, answering as a stream so the client can show the
 * answer being written rather than waiting for all of it.
 *
 * <p>
 * The endpoint itself belongs to the runtime starter: this class declares no mapping and speaks
 * no HTTP, it only carries {@code @AgentCoreInvocation}. The starter's own controller holds
 * {@code POST /invocations}, and dispatches to the method below through
 * {@code AgentCoreMethodInvoker}. That is the same arrangement every sub-agent in this
 * repository uses.
 *
 * <p>
 * Streaming survives that indirection, which is the one thing worth knowing here. The starter's
 * controller declares {@code Object} as its return type, so the obvious expectation is that a
 * {@code Flux} handed back through it would be serialised as an object rather than streamed --
 * but Spring MVC selects the emitter path from the value it is given, not from the declared
 * type, so the frames go out as they are produced. {@code SupervisorInvocationsTest} drives the
 * starter's controller through MockMvc to hold that true, because nothing in this class would
 * fail if it stopped being.
 *
 * <p>
 * One consequence of handing the endpoint back to the starter is worth stating: it maps
 * {@code /invocations} for {@code text/plain} as well as JSON, and offers JSON alongside
 * {@code text/event-stream} in {@code produces}. A caller that insists on
 * {@code Accept: application/json} therefore gets an empty 200 rather than a 406. Every invoker
 * of this runtime -- the frontend and the test client -- asks for {@code text/event-stream}, and
 * a caller that asks for nothing in particular is served the stream too.
 */
@Component
public class SupervisorInvocations {

    private final SupervisorAgent agent;

    private final ConverseEventStream eventStream;

    /**
     * Holds the images the browser tool captured while the model was working. They are
     * collected here rather than inside the agent because they belong to the response rather
     * than to the answer: the model never sees one, and the session they are filed under is
     * the one this request arrived on.
     */
    private final ScreenshotRelay screenshots;

    public SupervisorInvocations(SupervisorAgent agent, ConverseEventStream eventStream,
            ScreenshotRelay screenshots) {
        this.agent = agent;
        this.eventStream = eventStream;
        this.screenshots = screenshots;
    }

    /**
     * @param request the invocation body, which names what to ask under {@code prompt}
     * @param context the inbound headers, carrying the caller's token and session id
     * @return the answer as Converse event frames
     * <p>
     * The agent is called here rather than inside the returned stream so that a request that
     * cannot be served at all -- one carrying no prompt -- fails as an error status, before the
     * 200 and the first frame have gone out. Once the stream has opened, the only way left to
     * report a failure is the error frame the encoder appends.
     * <p>
     * Both this method and the class are public because the starter reaches them reflectively;
     * package-private either way fails the invocation with {@code IllegalAccessException}.
     */
    @AgentCoreInvocation
    public Flux<String> invoke(Map<String, Object> request, AgentCoreContext context) {
        var sessionId = context.getHeader(AgentCoreHeaders.SESSION_ID);
        // Passed as a supplier, not a value: the tool that fills the relay has not run yet, and
        // draining it now would take nothing and strand whatever it captures for the next turn.
        return eventStream.encode(agent.stream(request, context), () -> screenshots.drain(sessionId));
    }

}
