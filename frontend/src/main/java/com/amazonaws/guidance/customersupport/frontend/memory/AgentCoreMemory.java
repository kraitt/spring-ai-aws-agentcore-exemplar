package com.amazonaws.guidance.customersupport.frontend.memory;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.BedrockAgentCoreException;
import software.amazon.awssdk.services.bedrockagentcore.model.Content;
import software.amazon.awssdk.services.bedrockagentcore.model.Event;
import software.amazon.awssdk.services.bedrockagentcore.model.MemoryRecordSummary;
import software.amazon.awssdk.services.bedrockagentcore.model.PayloadType;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Reads what AgentCore Memory holds for one customer, in both halves.
 *
 * <p>
 * The two halves are different shapes and come from different calls. The short term half is
 * {@code ListEvents}: the turns the runtime recorded under one session, which appear as soon as
 * they are spoken. The long term half is {@code ListMemoryRecords} once per strategy: what
 * AgentCore extracted into that strategy's namespace in the background, which appears some time
 * after the turn that caused it and not at all if nothing was worth extracting.
 *
 * <p>
 * Both are addressed by an actor the caller supplies, never one the browser does. See
 * {@code MemoryController}.
 */
@Component
public class AgentCoreMemory {

    private static final Logger log = LoggerFactory.getLogger(AgentCoreMemory.class);

    /**
     * How much of each half is read. One page, deliberately: the panel is for seeing what
     * memory holds, and paging through a long history is a different feature from the one being
     * demonstrated.
     */
    private static final int PAGE_SIZE = 100;

    private final BedrockAgentCoreClient client;

    private final MemoryStrategies strategies;

    private final RecordContent content;

    private final Optional<String> memoryId;

    /**
     * The only constructor, deliberately. A second one taking the memory id directly would be
     * convenient for tests and would leave Spring with two candidates and no way to choose
     * between them, which fails on startup rather than at compile time and in no unit test.
     */
    public AgentCoreMemory(BedrockAgentCoreClient client, MemoryStrategies strategies, RecordContent content,
            DeploymentOutputs outputs) {
        this.client = client;
        this.strategies = strategies;
        this.content = content;
        this.memoryId = outputs.memoryId();
    }

    /**
     * @param actorId the customer whose memory is wanted
     * @param sessionId the conversation whose turns are wanted
     * @return both halves
     * @throws MemoryUnavailableException when the memory cannot be read at all, as opposed to
     * being read and found to hold nothing. The caller turns this into a status the panel can
     * report, rather than letting an unreadable memory present itself as an empty one
     */
    public MemoryView read(String actorId, String sessionId) {
        var id = memoryId.orElseThrow(() -> new MemoryUnavailableException(
                "The deployment outputs carry no memoryId, so this deployment has no AgentCore Memory to read."));
        try {
            return new MemoryView(actorId, sessionId, longTerm(id, actorId, sessionId), shortTerm(id, actorId,
                    sessionId));
        }
        catch (SdkException ex) {
            throw new MemoryUnavailableException("Could not read memory %s: %s".formatted(id, describe(ex)), ex);
        }
    }

    /**
     * @return this conversation's turns, oldest first
     * <p>
     * Sorted rather than taken as they arrive. The service returns the most recent first, and
     * the panel sits beside a transcript that reads oldest first -- an unsorted list would show
     * the same conversation backwards against the one next to it.
     */
    private List<ConversationEvent> shortTerm(String memory, String actorId, String sessionId) {
        return client
                .listEvents(request -> request.memoryId(memory)
                        .actorId(actorId)
                        .sessionId(sessionId)
                        // Without this the events come back as ids and timestamps with no text
                        // in them, and the panel shows a row per turn saying nothing.
                        .includePayloads(true)
                        .maxResults(PAGE_SIZE))
                .events()
                .stream()
                .map(AgentCoreMemory::asConversationEvent)
                .sorted(Comparator.comparing(ConversationEvent::at, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /**
     * @return one group per strategy, in the order the memory resource declares them
     * <p>
     * A strategy that has extracted nothing keeps its group, with no records in it. Dropping it
     * would leave the panel unable to distinguish "nothing extracted yet" from "no such
     * strategy", and the first is the normal state for the minute after a conversation, which
     * is exactly when someone is watching.
     */
    private List<StrategyRecords> longTerm(String memory, String actorId, String sessionId) {
        return strategies.declared().stream().flatMap(strategy -> strategy.namespaces().stream().map(template -> {
            var namespace = MemoryNamespace.resolve(template, actorId, sessionId);
            if (namespace.isEmpty()) {
                // Querying the placeholder as a literal would match nothing and reach the panel
                // as an empty strategy, which reads as "extracted nothing yet".
                log.info("Skipping namespace {} of strategy {}: it carries a placeholder that cannot be filled in",
                        template, strategy.name());
            }
            return namespace.map(resolved -> new StrategyRecords(strategy.name(), strategy.type(), resolved,
                    records(memory, resolved)));
        })).flatMap(Optional::stream).toList();
    }

    private List<ExtractedRecord> records(String memory, String namespace) {
        return client.listMemoryRecords(request -> request.memoryId(memory)
                .namespace(namespace)
                .maxResults(PAGE_SIZE)).memoryRecordSummaries().stream().map(this::asExtractedRecord).toList();
    }

    private static ConversationEvent asConversationEvent(Event event) {
        // One event carries a list of payloads, but the runtime writes one turn per event.
        // Taking the first conversational payload is what makes the row a turn; a blob payload
        // has no role or text and is not something the panel can show.
        return event.payload()
                .stream()
                .map(PayloadType::conversational)
                .filter(Objects::nonNull)
                .findFirst()
                .map(conversational -> new ConversationEvent(event.eventId(), event.eventTimestamp(),
                        conversational.roleAsString(), text(conversational.content())))
                .orElseGet(() -> new ConversationEvent(event.eventId(), event.eventTimestamp(), null, null));
    }

    private ExtractedRecord asExtractedRecord(MemoryRecordSummary summary) {
        var raw = summary.content();
        var readable = this.content.read(raw == null ? null : raw.text());
        return new ExtractedRecord(summary.memoryRecordId(), readable.text(), readable.categories(),
                summary.createdAt());
    }

    private static String text(Content content) {
        return content == null ? null : content.text();
    }

    /**
     * @param ex the exception the SDK raised
     * @return the most specific message available
     * <p>
     * {@link SdkException} rather than the service's own exception type, because the failure a
     * local run hits first is not one the service raised at all: having no credentials is
     * raised before any request is made, as an {@code SdkClientException}. Catching only the
     * service type would let that reach the browser as a 500 with no reason, which is the one
     * shape this whole path exists to avoid.
     */
    private static String describe(SdkException ex) {
        if (ex instanceof BedrockAgentCoreException service) {
            // The service's own message, which names the denied action on an access failure.
            var details = service.awsErrorDetails();
            if (details != null && details.errorMessage() != null) {
                return details.errorMessage();
            }
        }
        return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
    }

}
