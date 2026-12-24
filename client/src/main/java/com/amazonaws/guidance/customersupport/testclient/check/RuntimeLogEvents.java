package com.amazonaws.guidance.customersupport.testclient.check;

import java.time.Instant;
import java.util.List;

/**
 * Reads what a runtime logged and when, for the one mode that needs the timestamps.
 *
 * <p>
 * {@link RuntimeLogs} answers the question the checks ask -- did this appear in the logs -- and
 * throws the timestamps away, which is all those checks need. Showing a conversation is a
 * different question: the order events arrived in and how far apart they were <em>is</em> the
 * output. Rather than widen {@link RuntimeLogs} and make every check's stand-in carry a field
 * none of them look at, this is its own interface over the same reader; see
 * {@link CloudWatchRuntimeLogs}, which implements both.
 */
public interface RuntimeLogEvents extends AutoCloseable {

    /**
     * @param logGroup the runtime's log group
     * @param since the earliest event to read
     * @param limit how many events to keep at most, counted back from the newest: a window
     * holding more than this keeps its end, which is where anything worth reading about a
     * request that has just been served will be
     * @return the events, oldest first, empty when the runtime logged nothing in that window
     * @throws ResourceLookupException when the log group cannot be read, its absence included
     */
    List<Event> eventsSince(String logGroup, Instant since, int limit);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }

    /**
     * One line a runtime logged.
     *
     * @param at when CloudWatch recorded it
     * @param message what was logged, as it was logged -- JSON for the telemetry the agent
     * frameworks emit, plain text for everything else
     */
    record Event(Instant at, String message) {
    }
}
