package com.amazonaws.guidance.customersupport.frontend.memory;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.auth.CognitoTokens;
import com.amazonaws.guidance.customersupport.frontend.auth.SessionStore;
import com.amazonaws.guidance.customersupport.frontend.auth.UserSession;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeBedrockAgentCoreClient;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeBedrockAgentCoreControlClient;
import com.amazonaws.guidance.customersupport.frontend.testsupport.TestDeploymentOutputs;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import software.amazon.awssdk.services.bedrockagentcore.model.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Covers the endpoint the memory panel reads.
 *
 * <p>
 * Most of these are about the four states the panel has to tell apart: nobody signed in, memory
 * that cannot be read, memory read and holding nothing, and memory read and holding something.
 * The middle two look identical in a panel that reports them the same way, and the third is the
 * normal state for the first minute after a conversation.
 */
class MemoryControllerTest {

    private static final String MEMORY_ID = "customer_support_memory-7mDHqADj01";

    private static final DeploymentOutputs OUTPUTS = TestDeploymentOutputs.withMemory(MEMORY_ID);

    private static final Instant AT = Instant.parse("2026-08-10T14:02:00Z");

    private final FakeBedrockAgentCoreClient data = new FakeBedrockAgentCoreClient();

    private final FakeBedrockAgentCoreControlClient control = new FakeBedrockAgentCoreControlClient();

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new MemoryController(
            new AgentCoreMemory(data, new MemoryStrategies(control, OUTPUTS), new RecordContent(new ObjectMapper()),
                    OUTPUTS)))
            .build();

    @Test
    void refusesToReadMemoryBeforeSignIn() throws Exception {
        // Not merely a missing answer: the actor is derived from the session, so without one
        // there is no customer whose memory this could be.
        mockMvc.perform(get("/api/memory")).andExpect(status().isUnauthorized());
    }

    @Test
    void readsTheSignedInCustomersMemory() throws Exception {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));
        data.holding("/facts/CUST001", "record-1", AT, "Ordered a 4K monitor")
                .recording("conversation-1", "event-1", AT, "USER", "where is my order");

        mockMvc.perform(get("/api/memory").session(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actorId").value("CUST001"))
                .andExpect(jsonPath("$.sessionId").value("conversation-1"))
                .andExpect(jsonPath("$.longTerm[0].strategy").value("FactExtractor"))
                .andExpect(jsonPath("$.longTerm[0].namespace").value("/facts/CUST001"))
                .andExpect(jsonPath("$.longTerm[0].records[0].text").value("Ordered a 4K monitor"))
                .andExpect(jsonPath("$.shortTerm[0].text").value("where is my order"));
    }

    /**
     * The actor comes from the session and from nowhere else. Accepting one from the query
     * string would let any signed-in customer read any other customer's memory by guessing an
     * id -- and the ids are sequential.
     */
    @Test
    void ignoresAnActorTheBrowserAsksFor() throws Exception {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        mockMvc.perform(get("/api/memory").param("actorId", "CUST002").session(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actorId").value("CUST001"));
    }

    /**
     * Read successfully and holding nothing. The strategy is still named, so the panel can say
     * that this strategy has extracted nothing rather than leaving it out.
     */
    @Test
    void reportsAMemoryThatHoldsNothingYet() throws Exception {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        mockMvc.perform(get("/api/memory").session(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.longTerm[0].records").isEmpty())
                .andExpect(jsonPath("$.shortTerm").isEmpty());
    }

    /**
     * The state the whole design turns on. Answered as a status the panel renders differently,
     * carrying the reason, so an unreadable memory is never shown as an empty one.
     */
    @Test
    void reportsAMemoryItCannotRead() throws Exception {
        data.failingWith(AccessDeniedException.builder().message("not authorized to perform: ListEvents").build());
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));

        mockMvc.perform(get("/api/memory").session(signedIn()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value(containsString("ListEvents")));
    }

    /**
     * A customer the pool holds no customer id for. There is no actor to read memory under, and
     * saying so is more use than a 500 or an empty panel.
     */
    @Test
    void reportsACustomerWithNoActorToReadUnder() throws Exception {
        var session = new MockHttpSession();
        SessionStore.store(session, new UserSession("ada@example.com", tokens(), "conversation-1", Optional.empty()));

        mockMvc.perform(get("/api/memory").session(session))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value(containsString("customer_id")));
    }

    private static MockHttpSession signedIn() {
        var session = new MockHttpSession();
        SessionStore.store(session,
                new UserSession("ada@example.com", tokens(), "conversation-1", Optional.of("CUST001")));
        return session;
    }

    private static CognitoTokens tokens() {
        return new CognitoTokens("access-1", "refresh-1", Instant.now().plusSeconds(3600));
    }

}
