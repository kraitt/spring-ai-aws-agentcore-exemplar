package com.amazonaws.guidance.customersupport.testclient.check;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.cloudwatchlogs.model.FilterLogEventsRequest;
import software.amazon.awssdk.services.cloudwatchlogs.model.FilterLogEventsResponse;
import software.amazon.awssdk.services.cloudwatchlogs.model.FilteredLogEvent;
import software.amazon.awssdk.services.cloudwatchlogs.model.ResourceNotFoundException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the reader does with what CloudWatch hands back, the SDK stubbed out.
 *
 * <p>
 * The case that matters is the busy log group: CloudWatch pages oldest first, and the evidence
 * every check is looking for is the newest thing in the window. A reader that takes the first
 * page and stops reports on whatever the runtime was doing before the invocation.
 */
class CloudWatchRuntimeLogsTest {

    private static final String LOG_GROUP = "/aws/bedrock-agentcore/runtimes/agent-DEFAULT";

    private static final Instant SINCE = Instant.parse("2026-08-08T19:50:00Z");

    /** The requests the reader made, so the paging can be asserted on. */
    private final List<FilterLogEventsRequest> requests = new ArrayList<>();

    /**
     * @param pages what CloudWatch returns, one list of messages per page
     * @return a client handing them back in order, each page but the last carrying a token
     */
    private CloudWatchLogsClient paging(List<List<String>> pages) {
        return new StubClient(request -> {
            requests.add(request);
            var index = request.nextToken() == null ? 0 : Integer.parseInt(request.nextToken());
            var events = new ArrayList<FilteredLogEvent>();
            for (var message : pages.get(index)) {
                events.add(FilteredLogEvent.builder()
                    .message(message)
                    .timestamp(SINCE.toEpochMilli() + events.size())
                    .build());
            }
            var builder = FilterLogEventsResponse.builder().events(events);
            if (index + 1 < pages.size()) {
                builder.nextToken(String.valueOf(index + 1));
            }
            return builder.build();
        });
    }

    private static List<String> numbered(String prefix, int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(index -> prefix + index).toList();
    }

    @Test
    void keepsTheNewestEventsWhenTheWindowHoldsMoreThanTheBudget() {
        // The bug this exists for: 100 events of runtime noise ahead of the four that answer
        // the question. Reading the oldest 100 finds none of them.
        var noise = numbered("otlp publish failed ", 100);
        var evidence = List.of("starting for customer cust001", "session test-order-abc");
        var logs = new CloudWatchRuntimeLogs(paging(List.of(noise, evidence)));

        var messages = logs.messagesSince(LOG_GROUP, SINCE, 100);

        assertThat(messages).hasSize(100).endsWith("starting for customer cust001", "session test-order-abc");
    }

    @Test
    void readsEveryPageOfTheWindow() {
        var logs = new CloudWatchRuntimeLogs(paging(List.of(List.of("a"), List.of("b"), List.of("c"))));

        assertThat(logs.messagesSince(LOG_GROUP, SINCE, 10)).containsExactly("a", "b", "c");
        assertThat(requests).hasSize(3);
        assertThat(requests.getFirst().nextToken()).isNull();
        assertThat(requests.getFirst().startTime()).isEqualTo(SINCE.toEpochMilli());
        assertThat(requests.getFirst().logGroupName()).isEqualTo(LOG_GROUP);
    }

    @Test
    void keepsTheEventsOldestFirstAsTheChecksExpect() {
        var logs = new CloudWatchRuntimeLogs(paging(List.of(List.of("first", "second", "third"))));

        assertThat(logs.messagesSince(LOG_GROUP, SINCE, 2)).containsExactly("second", "third");
    }

    @Test
    void readsNothingWhenTheWindowIsEmpty() {
        var logs = new CloudWatchRuntimeLogs(paging(List.of(List.of())));

        assertThat(logs.messagesSince(LOG_GROUP, SINCE, 10)).isEmpty();
    }

    @Test
    void asksForNothingWhenNoBudgetWasGiven() {
        var logs = new CloudWatchRuntimeLogs(paging(List.of(List.of("a"))));

        assertThat(logs.messagesSince(LOG_GROUP, SINCE, 0)).isEmpty();
    }

    @Test
    void stopsWhenTheSameTokenComesBack() {
        // A token that never advances would otherwise page for ever.
        var logs = new CloudWatchRuntimeLogs(new StubClient(request -> {
            requests.add(request);
            return FilterLogEventsResponse.builder()
                .events(FilteredLogEvent.builder().message("a").timestamp(SINCE.toEpochMilli()).build())
                .nextToken("stuck")
                .build();
        }));

        assertThat(logs.messagesSince(LOG_GROUP, SINCE, 10)).containsExactly("a", "a");
        assertThat(requests).hasSize(2);
    }

    @Test
    void reportsALogGroupThatIsNotThere() {
        var logs = new CloudWatchRuntimeLogs(new StubClient(request -> {
            throw ResourceNotFoundException.builder().message("The specified log group does not exist.").build();
        }));

        assertThatThrownBy(() -> logs.messagesSince(LOG_GROUP, SINCE, 10))
            .isInstanceOf(ResourceLookupException.class)
            .hasMessageContaining("The specified log group does not exist.");
    }

    /** A client answering {@code filterLogEvents} and nothing else. */
    private record StubClient(
            java.util.function.Function<FilterLogEventsRequest, FilterLogEventsResponse> answer)
            implements
                CloudWatchLogsClient {

        @Override
        public FilterLogEventsResponse filterLogEvents(FilterLogEventsRequest request) {
            return answer.apply(request);
        }

        @Override
        public String serviceName() {
            return CloudWatchLogsClient.SERVICE_NAME;
        }

        @Override
        public void close() {
        }
    }
}
