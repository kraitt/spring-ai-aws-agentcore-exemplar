package com.amazonaws.guidance.customersupport.frontend.testsupport;

import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.Conversational;
import software.amazon.awssdk.services.bedrockagentcore.model.Content;
import software.amazon.awssdk.services.bedrockagentcore.model.Event;
import software.amazon.awssdk.services.bedrockagentcore.model.ListEventsRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.ListEventsResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.ListMemoryRecordsRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.ListMemoryRecordsResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.MemoryContent;
import software.amazon.awssdk.services.bedrockagentcore.model.MemoryRecordSummary;
import software.amazon.awssdk.services.bedrockagentcore.model.PayloadType;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Data plane stand-in for {@code ListEvents} and {@code ListMemoryRecords}.
 *
 * <p>
 * Events are held per session and records per namespace, so a test can assert that the reader
 * asked for the right conversation and resolved the right namespace rather than merely that it
 * asked for something.
 */
public class FakeBedrockAgentCoreClient implements BedrockAgentCoreClient {

    private final Map<String, List<Event>> eventsBySession = new LinkedHashMap<>();

    private final Map<String, List<MemoryRecordSummary>> recordsByNamespace = new LinkedHashMap<>();

    private final List<ListEventsRequest> eventsRequests = new ArrayList<>();

    private final List<ListMemoryRecordsRequest> recordRequests = new ArrayList<>();

    private RuntimeException failure;

    /**
     * Records one turn against a session.
     * @param sessionId the conversation it belongs to
     * @param eventId the event's id
     * @param at when it happened
     * @param role who spoke, as the service names it
     * @param text what was said
     */
    public FakeBedrockAgentCoreClient recording(String sessionId, String eventId, Instant at, String role,
            String text) {
        eventsBySession.computeIfAbsent(sessionId, key -> new ArrayList<>())
                .add(Event.builder()
                        .eventId(eventId)
                        .eventTimestamp(at)
                        .payload(PayloadType.builder()
                                .conversational(Conversational.builder()
                                        .role(role)
                                        .content(Content.builder().text(text).build())
                                        .build())
                                .build())
                        .build());
        return this;
    }

    /**
     * Puts an extracted record in a namespace.
     * @param namespace the fully resolved namespace, with no placeholders left
     * @param recordId the record's id
     * @param createdAt when AgentCore extracted it
     * @param text what it says
     */
    public FakeBedrockAgentCoreClient holding(String namespace, String recordId, Instant createdAt, String text) {
        recordsByNamespace.computeIfAbsent(namespace, key -> new ArrayList<>())
                .add(MemoryRecordSummary.builder()
                        .memoryRecordId(recordId)
                        .createdAt(createdAt)
                        .content(MemoryContent.builder().text(text).build())
                        .namespaces(namespace)
                        .build());
        return this;
    }

    /** Makes every subsequent call fail with {@code failure}. */
    public FakeBedrockAgentCoreClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** @return the last request {@code ListEvents} was called with */
    public ListEventsRequest lastEventsRequest() {
        return eventsRequests.getLast();
    }

    /** @return how many namespaces were read */
    public int recordRequestCount() {
        return recordRequests.size();
    }

    @Override
    public ListEventsResponse listEvents(ListEventsRequest request) {
        eventsRequests.add(request);
        if (failure != null) {
            throw failure;
        }
        return ListEventsResponse.builder()
                .events(eventsBySession.getOrDefault(request.sessionId(), List.of()))
                .build();
    }

    @Override
    public ListMemoryRecordsResponse listMemoryRecords(ListMemoryRecordsRequest request) {
        recordRequests.add(request);
        if (failure != null) {
            throw failure;
        }
        return ListMemoryRecordsResponse.builder()
                .memoryRecordSummaries(recordsByNamespace.getOrDefault(request.namespace(), List.of()))
                .build();
    }

    @Override
    public String serviceName() {
        return BedrockAgentCoreClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
