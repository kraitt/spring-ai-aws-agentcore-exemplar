package com.amazonaws.guidance.customersupport.testclient.check;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.cloudwatchlogs.model.CloudWatchLogsException;
import software.amazon.awssdk.services.cloudwatchlogs.model.FilteredLogEvent;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;

/**
 * Reads runtime logs through CloudWatch.
 *
 * <p>
 * One reader, two views of the same call: {@link RuntimeLogs} for the checks, which look for a
 * phrase and care nothing for when it was logged, and {@link RuntimeLogEvents} for the mode that
 * shows a conversation, where the timestamps are the output.
 */
public class CloudWatchRuntimeLogs implements RuntimeLogs, RuntimeLogEvents {

    private final CloudWatchLogsClient client;

    public CloudWatchRuntimeLogs(CloudWatchLogsClient client) {
        this.client = client;
    }

    /**
     * @param region the region the runtime is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    public static CloudWatchRuntimeLogs forRegion(String region, String profile) {
        var builder = CloudWatchLogsClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CloudWatchRuntimeLogs(builder.build());
    }

    @Override
    public List<String> messagesSince(String logGroup, Instant since, int limit) {
        return eventsSince(logGroup, since, limit).stream().map(Event::message).toList();
    }

    @Override
    public List<Event> eventsSince(String logGroup, Instant since, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        try {
            // CloudWatch pages oldest first, and what every caller here is looking for is the
            // newest thing in the window: an invocation that has just happened. So the window
            // is walked to its end and only the last `limit` events kept. Asking for one page
            // of `limit` instead -- which is what this did -- spends the whole budget on
            // whatever the runtime logged before the invocation, and on a runtime chatty
            // enough to fill it (a failing metrics exporter will do) the evidence is never
            // reached. That failure looks exactly like context that did not propagate.
            var kept = new ArrayDeque<Event>(limit);
            String token = null;
            do {
                final String page = token;
                var response = client
                    .filterLogEvents(request -> request.logGroupName(logGroup).startTime(since.toEpochMilli())
                        .nextToken(page));
                for (var event : response.events()) {
                    if (event.message() == null || event.timestamp() == null) {
                        continue;
                    }
                    if (kept.size() == limit) {
                        kept.removeFirst();
                    }
                    kept.addLast(toEvent(event));
                }
                // A token that comes back unchanged would page for ever; CloudWatch is not
                // supposed to do that, and this costs one comparison to not find out.
                token = response.nextToken() == null || response.nextToken().equals(token) ? null
                        : response.nextToken();
            }
            while (token != null);
            return List.copyOf(kept);
        }
        catch (CloudWatchLogsException ex) {
            // Including a log group that does not exist, which is a failure like any other: a
            // runtime with no log group has certainly not served a request.
            throw new ResourceLookupException("Failed to query CloudWatch logs: " + describe(ex), ex);
        }
    }

    private static Event toEvent(FilteredLogEvent event) {
        return new Event(Instant.ofEpochMilli(event.timestamp()), event.message());
    }

    /**
     * @param ex the exception CloudWatch raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and an NPE here would abort
     * the run rather than reporting the check as failed
     */
    private static String describe(CloudWatchLogsException ex) {
        var details = ex.awsErrorDetails();
        if (details != null && details.errorMessage() != null) {
            return details.errorMessage();
        }
        return ex.getMessage();
    }

    @Override
    public void close() {
        client.close();
    }
}
