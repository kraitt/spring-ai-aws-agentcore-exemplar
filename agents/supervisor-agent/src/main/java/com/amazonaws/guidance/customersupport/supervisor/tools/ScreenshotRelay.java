package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Carries the images {@link BrowserTool} captured from the tool call that produced them to the
 * stream that sends them, without routing them through the model in between.
 *
 * <p>
 * A tool returns a string, and that string goes into the model's context. The browser
 * sub-agent's answer carries a base64 PNG, which must not: it would cost a few hundred
 * kilobytes of context per capture and the model can do nothing with it. So the tool takes the
 * image out of its answer and leaves it here, keyed by the session the customer's request
 * arrived on, and the stream drains it once the model has finished writing.
 *
 * <p>
 * Keyed by session rather than held in a thread local because the two ends run on different
 * threads: tools execute on whatever thread Spring AI's tool loop is using, and the frames are
 * emitted from the reactive stream afterwards.
 *
 * <p>
 * Both bounds exist because either alone leaks. A turn that fails after the capture but before
 * the drain never collects its images, so entries expire; and enough sessions inside one expiry
 * window would still grow without limit, so the oldest are evicted at the cap.
 */
@Component
public class ScreenshotRelay {

    private static final Logger logger = LoggerFactory.getLogger(ScreenshotRelay.class);

    /**
     * How long an uncollected capture is kept. Generous next to the seconds between a tool
     * returning and a stream closing, because the only cost of keeping one slightly too long
     * is memory, while dropping one too early loses a picture the customer asked for.
     */
    private static final Duration DEFAULT_TIME_TO_LIVE = Duration.ofMinutes(5);

    /** Sessions held at once before the oldest is evicted. */
    private static final int DEFAULT_MAX_SESSIONS = 500;

    /** The clock, so expiry can be asserted in a test rather than waited out. */
    @FunctionalInterface
    public interface Ticker {

        Instant now();
    }

    private record Pending(Instant capturedAt, List<Screenshot> screenshots) {
    }

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    private final Duration timeToLive;

    private final int maxSessions;

    private final Ticker ticker;

    public ScreenshotRelay() {
        this(DEFAULT_TIME_TO_LIVE, DEFAULT_MAX_SESSIONS, Instant::now);
    }

    ScreenshotRelay(Duration timeToLive, int maxSessions, Ticker ticker) {
        this.timeToLive = timeToLive;
        this.maxSessions = maxSessions;
        this.ticker = ticker;
    }

    /**
     * Files what a capture produced against the session that asked for it.
     * @param sessionId the session the customer's request arrived on, ignored when absent --
     * an image no stream can be told about would only surface on someone else's turn
     * @param screenshots what was captured, ignored when empty
     */
    void add(String sessionId, List<Screenshot> screenshots) {
        if (sessionId == null || sessionId.isBlank() || screenshots.isEmpty()) {
            return;
        }
        sweep();
        pending.compute(sessionId, (key, existing) -> {
            var combined = new ArrayList<Screenshot>();
            if (existing != null) {
                combined.addAll(existing.screenshots());
            }
            combined.addAll(screenshots);
            // Timestamped from the latest capture, so a long turn that keeps capturing does
            // not expire out from under itself.
            return new Pending(ticker.now(), List.copyOf(combined));
        });
        evictOldestBeyondCapacity();
    }

    /**
     * @param sessionId the session whose answer is being sent
     * @return everything captured during that session's turn, empty when nothing was
     * <p>
     * Removes what it returns. The next turn on the same session must not inherit the last
     * one's picture.
     */
    public List<Screenshot> drain(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return List.of();
        }
        var taken = pending.remove(sessionId);
        return taken == null ? List.of() : taken.screenshots();
    }

    /** @return whether anything is waiting to be collected; for tests and for logging */
    boolean isEmpty() {
        return pending.isEmpty();
    }

    /** Drops captures nothing ever came back for. */
    private void sweep() {
        var cutoff = ticker.now().minus(timeToLive);
        pending.entrySet().removeIf(entry -> {
            boolean expired = entry.getValue().capturedAt().isBefore(cutoff);
            if (expired) {
                logger.warn("Dropping {} uncollected screenshot(s) for session {}",
                        entry.getValue().screenshots().size(), entry.getKey());
            }
            return expired;
        });
    }

    private void evictOldestBeyondCapacity() {
        while (pending.size() > maxSessions) {
            pending.entrySet()
                    .stream()
                    .min(Comparator.comparing(entry -> entry.getValue().capturedAt()))
                    .map(Map.Entry::getKey)
                    .ifPresent(oldest -> {
                        logger.warn("Screenshot relay is full; dropping the capture for session {}", oldest);
                        pending.remove(oldest);
                    });
        }
    }
}
