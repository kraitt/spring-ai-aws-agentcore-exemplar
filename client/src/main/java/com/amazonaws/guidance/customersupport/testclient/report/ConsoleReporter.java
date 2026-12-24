package com.amazonaws.guidance.customersupport.testclient.report;

import com.amazonaws.guidance.customersupport.testclient.AgentScenario;
import com.amazonaws.guidance.customersupport.testclient.invoke.InvocationEventListener;
import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Prints the harness's progress and its closing summary.
 *
 * <p>
 * The emoji are deliberate: this is what anyone running the scenarios reads, and the marks are
 * what makes a long run skimmable. This class decides nothing about pass or fail -- it renders
 * what it is handed.
 */
@Component
public class ConsoleReporter implements InvocationEventListener {

    private static final String RULE = "=".repeat(70);

    private static final String THIN_RULE = "-".repeat(70);

    private final PrintStream out;

    private final StreamingTextPrinter textPrinter;

    /** Whether the block being read has already been shown delta by delta. */
    private boolean streaming;

    /**
     * Wired by Spring against standard output.
     * <p>
     * Spring picks this one because it is the only no-arg constructor and {@link PrintStream}
     * is not a bean; tests use the other and supply their own stream.
     */
    public ConsoleReporter() {
        this(System.out);
    }

    public ConsoleReporter(PrintStream out) {
        this.out = out;
        this.textPrinter = new StreamingTextPrinter(out);
    }

    public void runStarting(int scenarioCount, int customerCount) {
        out.println(RULE);
        out.println("Customer Support Supervisor Agent Test (HTTP/JWT)");
        out.println(RULE);
        out.printf("%n🎯 Testing %d scenario(s)%n", scenarioCount);
        out.printf("👤 Testing %d customer(s)%n", customerCount);
    }

    public void customerStarting(String customerId) {
        out.printf("%n%s%nCustomer: %s%n%s%n", RULE, customerId, RULE);
    }

    public void scenarioStarting(AgentScenario scenario, String sessionId) {
        out.printf("%n%s Testing %s%n", scenario.emoji(), scenario.displayName());
        out.println(THIN_RULE);
        out.printf("🔑 Session ID: %s%n", sessionId);
        out.printf("📤 Sending query: %s%n", scenario.prompt());
    }

    public void authenticating(String email) {
        out.printf("🔐 Authenticating as %s...%n", email);
    }

    public void throttlePause(int seconds) {
        out.printf("%n⏳ Waiting %d seconds to avoid throttling...%n", seconds);
    }

    public void invocationFailed(String reason) {
        endText();
        out.printf("❌ %s%n", reason);
    }

    public void logWritten(Path logFile) {
        endText();
        out.printf("📝 Full event log: %s%n", logFile);
    }

    /**
     * Names the PNGs the supervisor's browser tool captured during a turn.
     * <p>
     * Paths rather than pictures: the image cannot be shown in a terminal, and the point of
     * writing it out is that somebody can open it.
     * @param files what was written, empty when the turn captured nothing
     * @param failures one message per image that arrived but could not be written
     */
    public void screenshotsWritten(List<Path> files, List<String> failures) {
        endText();
        files.forEach(file -> out.printf("🖼️  Screenshot: %s%n", file));
        failures.forEach(failure -> out.printf("⚠️  %s%n", failure));
    }

    /**
     * Shows the answer as it is written.
     * <p>
     * Only the text reaches the screen: the frames that carry it are wire detail, and go to the
     * event log instead.
     */
    @Override
    public void onTextDelta(String delta) {
        if (!streaming) {
            heading();
            streaming = true;
        }
        textPrinter.write(delta);
    }

    /**
     * @param text the whole of a block of assistant text
     * <p>
     * Printed only when nothing was streamed for it. The streaming path has already shown this
     * same text delta by delta, so printing it here too would show the answer twice; a body
     * that is not an event stream raises this without any deltas, and that one is printed.
     */
    @Override
    public void onText(String text) {
        if (!streaming) {
            heading();
            textPrinter.write(text);
        }
        endText();
    }

    private void heading() {
        out.printf("%n💬 Response%n");
    }

    /**
     * Closes an answer left part way.
     * <p>
     * A stream cut off before its block closed leaves text held for wrapping and a line still
     * open; without this the next thing printed would be run onto the end of it. Does nothing
     * when no answer is open.
     */
    private void endText() {
        textPrinter.finish();
        streaming = false;
    }

    @Override
    public void onToolUse(String toolName, String query) {
        out.printf("   🔧 %s: %s%n", toolName, query);
    }

    @Override
    public void onToolResult(String toolName, String status, String resultText) {
        out.printf("   ✅ %s (%s): %s%n", toolName, status, resultText);
    }

    @Override
    public void onMessageStop(String stopReason) {
        if ("end_turn".equals(stopReason)) {
            out.println("📄 Response complete");
        }
    }

    /**
     * @param outcomes every scenario that ran, in the order it ran
     */
    public void renderSummary(List<TestOutcome> outcomes) {
        out.printf("%n%s%nTest Summary%n%s%n", RULE, RULE);
        for (TestOutcome outcome : outcomes) {
            out.printf("%s: %s - %s %s%n", outcome.passed() ? "✅ PASS" : "❌ FAIL", outcome.customerId(),
                    outcome.scenario().emoji(), outcome.scenario().displayName());
        }
        long passed = outcomes.stream().filter(TestOutcome::passed).count();
        out.printf("%nResults: %d/%d tests passed%n", passed, outcomes.size());
        out.println(RULE);
    }
}
