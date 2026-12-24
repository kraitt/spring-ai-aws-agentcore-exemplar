package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ScreenshotRelayTest {

    private static final Screenshot SHOT = new Screenshot("https://example.com", 1456, 819, "data:image/png;base64,x");

    private final ScreenshotRelay relay = new ScreenshotRelay();

    @Test
    void handsBackWhatWasPutInUnderTheSameSession() {
        relay.add("session-1", List.of(SHOT));

        assertThat(relay.drain("session-1")).containsExactly(SHOT);
    }

    @Test
    void keepsSessionsApart() {
        relay.add("session-1", List.of(SHOT));

        assertThat(relay.drain("session-2")).isEmpty();
        assertThat(relay.drain("session-1")).containsExactly(SHOT);
    }

    /** Two captures in one turn both belong to that turn's answer. */
    @Test
    void accumulatesEveryCaptureWithinATurn() {
        var second = new Screenshot("https://example.org", 800, 600, "data:image/png;base64,y");

        relay.add("session-1", List.of(SHOT));
        relay.add("session-1", List.of(second));

        assertThat(relay.drain("session-1")).containsExactly(SHOT, second);
    }

    /**
     * Draining removes. The next turn on the same session must not inherit the last turn's
     * picture, which is the failure mode a plain get-and-keep would have.
     */
    @Test
    void forgetsWhatItHandedBack() {
        relay.add("session-1", List.of(SHOT));
        relay.drain("session-1");

        assertThat(relay.drain("session-1")).isEmpty();
        assertThat(relay.isEmpty()).isTrue();
    }

    @Test
    void ignoresACaptureWithNoSessionToFileItUnder() {
        relay.add(null, List.of(SHOT));
        relay.add("", List.of(SHOT));

        assertThat(relay.isEmpty()).isTrue();
    }

    @Test
    void ignoresAnEmptyCapture() {
        relay.add("session-1", List.of());

        assertThat(relay.isEmpty()).isTrue();
    }

    /**
     * A turn that fails between the tool returning and the stream draining leaves its images
     * behind. Without expiry those accumulate for the lifetime of the runtime, holding
     * megabytes of base64 that nothing will ever read.
     */
    @Test
    void dropsWhatWasNeverCollected() {
        var clock = new MutableClock(Instant.parse("2026-08-09T10:00:00Z"));
        var expiring = new ScreenshotRelay(Duration.ofMinutes(5), 100, clock);

        expiring.add("abandoned", List.of(SHOT));
        clock.advance(Duration.ofMinutes(6));
        expiring.add("later", List.of(SHOT));

        assertThat(expiring.drain("abandoned")).isEmpty();
        assertThat(expiring.drain("later")).containsExactly(SHOT);
    }

    /**
     * Expiry alone is not a bound: enough concurrent sessions inside one expiry window still
     * grow without limit, so the oldest are dropped once the cap is reached.
     */
    @Test
    void dropsTheOldestSessionWhenFull() {
        var clock = new MutableClock(Instant.parse("2026-08-09T10:00:00Z"));
        var tiny = new ScreenshotRelay(Duration.ofMinutes(5), 2, clock);

        tiny.add("first", List.of(SHOT));
        clock.advance(Duration.ofSeconds(1));
        tiny.add("second", List.of(SHOT));
        clock.advance(Duration.ofSeconds(1));
        tiny.add("third", List.of(SHOT));

        assertThat(tiny.drain("first")).isEmpty();
        assertThat(tiny.drain("second")).containsExactly(SHOT);
        assertThat(tiny.drain("third")).containsExactly(SHOT);
    }

    /** A hand-wound clock, so expiry is asserted rather than waited out. */
    private static final class MutableClock implements ScreenshotRelay.Ticker {

        private Instant now;

        private MutableClock(Instant start) {
            this.now = start;
        }

        private void advance(Duration by) {
            this.now = this.now.plus(by);
        }

        @Override
        public Instant now() {
            return now;
        }
    }
}
