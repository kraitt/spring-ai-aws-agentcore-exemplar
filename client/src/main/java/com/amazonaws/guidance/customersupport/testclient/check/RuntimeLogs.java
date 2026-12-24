package com.amazonaws.guidance.customersupport.testclient.check;

import java.time.Instant;
import java.util.List;

/**
 * Reads what a runtime logged, so the check need not know about CloudWatch.
 */
public interface RuntimeLogs extends AutoCloseable {

    /**
     * @param logGroup the runtime's log group
     * @param since the moment the invocation started; earlier events belong to another run
     * @param limit how many events to keep at most, counted back from the newest: a window
     * holding more than this keeps its end, which is where the invocation being checked is
     * @return the messages, oldest first, empty when the runtime logged nothing in that window
     * @throws ResourceLookupException when the log group cannot be read, its absence included
     * -- a runtime that has never logged has no group, which is itself the finding
     */
    List<String> messagesSince(String logGroup, Instant since, int limit);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }
}
