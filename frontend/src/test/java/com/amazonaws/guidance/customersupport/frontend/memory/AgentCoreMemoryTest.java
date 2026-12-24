package com.amazonaws.guidance.customersupport.frontend.memory;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeBedrockAgentCoreClient;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeBedrockAgentCoreControlClient;
import com.amazonaws.guidance.customersupport.frontend.testsupport.TestDeploymentOutputs;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.bedrockagentcore.model.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Covers reading both halves of what AgentCore Memory holds for one customer.
 *
 * <p>
 * The two halves come from different calls against different shapes: the short term half is the
 * events the runtime recorded for one session, and the long term half is the records the
 * strategies extracted into their own namespaces in the background.
 */
class AgentCoreMemoryTest {

    private static final String MEMORY_ID = "customer_support_memory-7mDHqADj01";

    private static final DeploymentOutputs OUTPUTS = TestDeploymentOutputs.withMemory(MEMORY_ID);

    private static final String ACTOR = "CUST001";

    private static final String SESSION = "conversation-1";

    private static final Instant FIRST = Instant.parse("2026-08-10T14:02:00Z");

    private static final Instant SECOND = Instant.parse("2026-08-10T14:03:00Z");

    private final FakeBedrockAgentCoreClient data = new FakeBedrockAgentCoreClient();

    private final FakeBedrockAgentCoreControlClient control = new FakeBedrockAgentCoreControlClient();

    private final AgentCoreMemory memory =
            new AgentCoreMemory(data, new MemoryStrategies(control, OUTPUTS), new RecordContent(new ObjectMapper()),
                    OUTPUTS);

    @Test
    void readsThisConversationsTurnsAsTheShortTermHalf() {
        data.recording(SESSION, "event-1", FIRST, "USER", "where is my order")
                .recording(SESSION, "event-2", SECOND, "ASSISTANT", "Order #4471 shipped Tuesday");

        assertThat(memory.read(ACTOR, SESSION).shortTerm())
                .extracting(ConversationEvent::role, ConversationEvent::text)
                .containsExactly(tuple("USER", "where is my order"),
                        tuple("ASSISTANT", "Order #4471 shipped Tuesday"));
    }

    /**
     * The transcript above the panel reads oldest first, and the events have to match it. The
     * service returns them newest first, so an unsorted panel would show the conversation
     * backwards against the one it sits beside.
     */
    @Test
    void ordersTheTurnsOldestFirstHoweverTheyArrive() {
        data.recording(SESSION, "event-2", SECOND, "ASSISTANT", "Order #4471 shipped Tuesday")
                .recording(SESSION, "event-1", FIRST, "USER", "where is my order");

        assertThat(memory.read(ACTOR, SESSION).shortTerm()).extracting(ConversationEvent::text)
                .containsExactly("where is my order", "Order #4471 shipped Tuesday");
    }

    @Test
    void asksOnlyForTheConversationBeingLookedAt() {
        memory.read(ACTOR, SESSION);

        var request = data.lastEventsRequest();
        assertThat(request.memoryId()).isEqualTo(MEMORY_ID);
        assertThat(request.actorId()).isEqualTo(ACTOR);
        assertThat(request.sessionId()).isEqualTo(SESSION);
        // Without this the events come back as ids and timestamps with no text in them.
        assertThat(request.includePayloads()).isTrue();
    }

    @Test
    void readsEachStrategysRecordsIntoItsOwnGroup() {
        control.declaring("str-1", "FactExtractor", "SEMANTIC", List.of("/facts/{actorId}"));
        data.holding("/facts/CUST001", "record-1", FIRST, "Ordered a 4K monitor");

        assertThat(memory.read(ACTOR, SESSION).longTerm()).singleElement().satisfies(group -> {
            assertThat(group.strategy()).isEqualTo("FactExtractor");
            assertThat(group.namespace()).isEqualTo("/facts/CUST001");
            assertThat(group.records()).extracting(ExtractedRecord::text).containsExactly("Ordered a 4K monitor");
        });
    }

    /**
     * What the deployed {@code PreferenceLearner} actually writes. Without this the panel shows
     * a wall of escaped JSON where it should show a sentence -- a failure no fake would have
     * revealed, because a fake writes whatever shape the test assumed.
     */
    @Test
    void showsAPreferenceAsTheSentenceInsideIt() {
        control.declaring("str-2", "PreferenceLearner", "USER_PREFERENCE", List.of("/preferences/{actorId}"));
        data.holding("/preferences/CUST001", "record-2", FIRST, """
                {"context":"The user explicitly requested a laptop recommendation.",\
                "preference":"Interested in getting a laptop recommendation",\
                "categories":["technology","laptops"]}""");

        assertThat(memory.read(ACTOR, SESSION).longTerm()).singleElement().satisfies(group -> {
            assertThat(group.records()).extracting(ExtractedRecord::text)
                    .containsExactly("Interested in getting a laptop recommendation");
            assertThat(group.records().getFirst().categories()).containsExactly("technology", "laptops");
        });
    }

    /** The session-scoped namespaces need both halves of the conversation id filled in. */
    @Test
    void fillsInTheSessionForANamespaceScopedToOne() {
        control.declaring("str-3", "SessionSummarizer", "SUMMARIZATION",
                List.of("/summaries/{actorId}/{sessionId}"));
        data.holding("/summaries/CUST001/conversation-1", "record-3", FIRST, "Asked about order 4471.");

        assertThat(memory.read(ACTOR, SESSION).longTerm()).singleElement()
                .satisfies(group -> assertThat(group.records()).hasSize(1));
    }

    /**
     * A strategy that has extracted nothing yet is still named, with no records under it.
     * Dropping it would leave the panel unable to say which of "nothing extracted yet" and
     * "no such strategy" it is looking at -- and the first is the normal state for the first
     * minute after a conversation, which is exactly when someone is watching.
     */
    @Test
    void namesAStrategyThatHasExtractedNothingYet() {
        control.declaring("str-2", "PreferenceLearner", "USER_PREFERENCE", List.of("/preferences/{actorId}"));

        assertThat(memory.read(ACTOR, SESSION).longTerm()).singleElement().satisfies(group -> {
            assertThat(group.strategy()).isEqualTo("PreferenceLearner");
            assertThat(group.records()).isEmpty();
        });
    }

    /**
     * Querying an unresolved placeholder as a literal would match nothing and be reported as an
     * empty strategy, which reads as "extracted nothing yet" rather than as "not looked at".
     */
    @Test
    void leavesOutANamespaceItCannotResolve() {
        control.declaring("str-4", "Custom", "SEMANTIC", List.of("/custom/{memoryStrategyId}"));

        assertThat(memory.read(ACTOR, SESSION).longTerm()).isEmpty();
        assertThat(data.recordRequestCount()).isZero();
    }

    @Test
    void namesTheActorAndConversationItRead() {
        var view = memory.read(ACTOR, SESSION);

        assertThat(view.actorId()).isEqualTo(ACTOR);
        assertThat(view.sessionId()).isEqualTo(SESSION);
    }

    /**
     * The failure a local run hits first. Raised before any request is made, so it is an
     * {@code SdkClientException} and not one of the service's own -- a catch written only for
     * the latter answers the panel with a 500 and no reason.
     */
    @Test
    void reportsHavingNoCredentialsAtAll() {
        data.failingWith(SdkClientException.builder()
                .message("Unable to load credentials from any of the providers in the chain")
                .build());

        assertThatThrownBy(() -> memory.read(ACTOR, SESSION)).isInstanceOf(MemoryUnavailableException.class)
                .hasMessageContaining("credentials");
    }

    /**
     * The panel needs {@code bedrock-agentcore:ListEvents}, which nothing else in this
     * application has ever needed. Reported rather than swallowed, so a missing permission does
     * not present itself as a conversation nothing was recorded for.
     */
    @Test
    void reportsCredentialsThatMayNotReadTheEvents() {
        data.failingWith(AccessDeniedException.builder().message("not authorized to perform: ListEvents").build());

        assertThatThrownBy(() -> memory.read(ACTOR, SESSION)).isInstanceOf(MemoryUnavailableException.class)
                .hasMessageContaining("ListEvents");
    }

}
