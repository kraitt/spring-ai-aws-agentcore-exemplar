package com.amazonaws.guidance.customersupport.testclient.report;

import com.amazonaws.guidance.customersupport.testclient.AgentScenario;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleReporterTest {

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    private final ConsoleReporter reporter = new ConsoleReporter(
            new PrintStream(captured, true, StandardCharsets.UTF_8));

    private String output() {
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void marksEachOutcomeInTheSummary() {
        reporter.renderSummary(List.of(new TestOutcome("c001", AgentScenario.ORDER, true),
                new TestOutcome("c001", AgentScenario.MULTI, false)));

        assertThat(output()).contains("✅ PASS: c001 - 📦 Order Management Agent");
        assertThat(output()).contains("❌ FAIL: c001 - 🎯 Multi-Agent Coordination");
    }

    @Test
    void countsThePassesInTheSummary() {
        reporter.renderSummary(List.of(new TestOutcome("c001", AgentScenario.ORDER, true),
                new TestOutcome("c002", AgentScenario.ORDER, true),
                new TestOutcome("c002", AgentScenario.MULTI, false)));

        assertThat(output()).contains("Results: 2/3 tests passed");
    }

    @Test
    void handlesAnEmptySummary() {
        reporter.renderSummary(List.of());

        assertThat(output()).contains("Results: 0/0 tests passed");
    }

    @Test
    void namesTheScenarioAndSessionWhenAScenarioStarts() {
        reporter.scenarioStarting(AgentScenario.PRODUCT, "test-product-abc");

        assertThat(output()).contains("🛍️").contains("Product Recommendation Agent").contains("test-product-abc");
    }

    @Test
    void marksAFailedInvocationWithACross() {
        reporter.invocationFailed("Order Management Agent failed: timeout");

        assertThat(output()).contains("❌ Order Management Agent failed: timeout");
    }

    @Test
    void printsTheAnswerAsItStreamsIn() {
        reporter.onTextDelta("You have 3 orders");
        reporter.onTextDelta(" awaiting delivery.");
        reporter.onText("You have 3 orders awaiting delivery.");

        assertThat(output()).contains("💬 Response");
        assertThat(output()).contains("  You have 3 orders awaiting delivery.");
    }

    /**
     * The same text arrives twice -- delta by delta and then whole -- and the whole must not be
     * printed under the deltas that already showed it.
     */
    @Test
    void printsAStreamedAnswerOnlyOnce() {
        reporter.onTextDelta("You have 3 orders.");
        reporter.onText("You have 3 orders.");

        assertThat(output().split("You have 3 orders\\.", -1)).hasSize(2);
    }

    /** A body that is not an event stream raises no deltas, so the whole text is all there is. */
    @Test
    void printsAnAnswerThatArrivedWithoutDeltas() {
        reporter.onText("Here are your orders.");

        assertThat(output()).contains("  Here are your orders.");
    }

    /** The frames themselves are wire detail: they belong in the event log, not on the screen. */
    @Test
    void printsNoneOfTheFramesTheTextArrivedIn() {
        reporter.onSseFrame("{\"event\":{\"contentBlockDelta\":{\"contentBlockIndex\":0,"
                + "\"delta\":{\"text\":\"hello\"}}}}");
        reporter.onNonSseLine("data:{\"event\":{\"messageStart\":{\"role\":\"assistant\"}}}");

        assertThat(output()).isEmpty();
    }

    @Test
    void closesAnAnswerCutOffPartWayBeforePrintingAnythingElse() {
        reporter.onTextDelta("You have 3 orders");
        reporter.invocationFailed("Order Management Agent failed: timeout");

        assertThat(output().lines()).contains("  You have 3 orders");
        assertThat(output()).contains("❌ Order Management Agent failed: timeout");
    }

    @Test
    void showsToolActivityAsItArrives() {
        reporter.onToolUse("order_management_lookup", "recent orders");
        reporter.onToolResult("order_management_lookup", "success", "3 orders");

        assertThat(output()).contains("🔧 order_management_lookup: recent orders");
        assertThat(output()).contains("✅ order_management_lookup (success): 3 orders");
    }
}
