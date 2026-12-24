package com.amazonaws.guidance.customersupport.testclient.subagent;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.InvocationTarget;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.check.RuntimeLogs;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SubAgentValidatorTest {

    private static final String RUNTIME_ARN =
            "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/order_management-abc123";

    private static final List<String> HEALTHY_LOGS = List.of("Validating Authorization header",
            "Invoked tool order_management_get_orders", "Returned 3 orders");

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final SubAgentReporter reporter = new SubAgentReporter(
            new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8)));

    /** Every query the validator sent, so the tests can see which test asked what. */
    private final List<String> asked = new ArrayList<>();

    /** Every session the validator opened, so the tests can see how they were named. */
    private final List<String> sessions = new ArrayList<>();

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    private static InvocationTarget target() {
        return new InvocationTarget(RUNTIME_ARN, "eu-west-1", "a-token", "cust001");
    }

    /**
     * @param answers what each successive invocation answers with
     * @return a validator whose invoker replays them
     */
    private SubAgentValidator validator(List<RuntimeInvoker.Invocation> answers) {
        var remaining = new ArrayList<>(answers);
        var invoker = new RuntimeInvoker((RestClient) null) {
            @Override
            public Invocation invoke(String runtimeArn, String region, String token, String customerId,
                    String sessionId, Payload payload, String query) {
                asked.add(query);
                sessions.add(sessionId);
                return remaining.remove(0);
            }
        };
        return new SubAgentValidator(invoker, reporter);
    }

    private static RuntimeInvoker.Invocation answered(int status, String body) {
        return new RuntimeInvoker.Invocation("https://bedrock-agentcore.eu-west-1.amazonaws.com/runtimes/x", status,
                body);
    }

    /** @return two successful invocations, one for each test */
    private static List<RuntimeInvoker.Invocation> twoHealthyAnswers() {
        return List.of(answered(200, "{\"response\":\"3 orders\"}"), answered(200, "{\"response\":\"all in stock\"}"));
    }

    /** @return a validator whose invocations both succeed */
    private SubAgentValidator workingAgent() {
        return validator(twoHealthyAnswers());
    }

    private static RuntimeLogs logging(List<String> messages) {
        return (logGroup, since, limit) -> messages;
    }

    private List<String> validate(SubAgentValidator validator, RuntimeLogs logs) {
        return validator.validate(ExpectedSubAgent.ORDER_MANAGEMENT, target(), logs, Duration.ZERO);
    }

    @Test
    void passesAnAgentThatAnswersAndReachesItsTools() {
        var issues = validate(workingAgent(), logging(HEALTHY_LOGS));

        assertThat(issues).isEmpty();
        assertThat(output()).contains("Test 1: Order Management Runtime Invocation")
            .contains("✓ Status: HTTP 200")
            .contains("Test 2: Order Management Gateway Tool Usage")
            .contains("✓ Found 3 log events")
            .contains("✓ Tool invocation: true")
            .contains("✓ No sensitive data: true")
            .contains("✓ PASSED");
    }

    @Test
    void asksEachTestsOwnQuery() {
        validate(workingAgent(), logging(HEALTHY_LOGS));

        assertThat(asked).containsExactly("Show me my recent orders",
                "Check my order status and inventory availability");
    }

    @Test
    void failsTheFirstTestOnANonSuccessStatus() {
        var refused = validator(List.of(answered(403, "{\"message\":\"Forbidden\"}"), answered(200, "{\"ok\":1}")));

        var issues = validate(refused, logging(HEALTHY_LOGS));

        assertThat(issues).contains("Runtime invocation failed (HTTP 403)");
        assertThat(output()).contains("  Error response: {\"message\":\"Forbidden\"}");
    }

    @Test
    void failsTheFirstTestOnAnEmptyBody() {
        var silent = validator(List.of(answered(200, ""), answered(200, "{\"ok\":1}")));

        assertThat(validate(silent, logging(HEALTHY_LOGS))).contains("Response body is empty");
    }

    @Test
    void runsTheSecondTestEvenAfterTheFirstFailed() {
        var firstBroken = validator(List.of(answered(500, "boom"), answered(200, "{\"ok\":1}")));

        var issues = validate(firstBroken, logging(HEALTHY_LOGS));

        assertThat(issues).containsExactly("Runtime invocation failed (HTTP 500)");
        assertThat(output()).contains("Test 2: Order Management Gateway Tool Usage").contains("✓ Found 3 log events");
    }

    @Test
    void failsTheSecondTestWhenItsOwnInvocationFails() {
        var secondBroken = validator(List.of(answered(200, "{\"ok\":1}"), answered(503, "unavailable")));

        var issues = validate(secondBroken, logging(HEALTHY_LOGS));

        assertThat(issues).containsExactly("Agent invocation failed (HTTP 503)");
    }

    @Test
    void failsTheSecondTestWhenTheRuntimeLoggedNothing() {
        assertThat(validate(workingAgent(), logging(List.of()))).containsExactly("No log events found");
    }

    @Test
    void failsTheSecondTestWhenNothingShowsTheAgentWorking() {
        var quiet = logging(List.of("Started", "Finished in 4s"));

        assertThat(validate(workingAgent(), quiet))
            .containsExactly("No evidence of tool/gateway usage in logs");
    }

    @Test
    void failsTheSecondTestWhenSomethingSensitiveWasLogged() {
        var leaky = logging(List.of("Invoked tool with header Authorization: Bearer eyJhbGciOi"));

        assertThat(validate(workingAgent(), leaky)).containsExactly("Sensitive data found in logs");
        assertThat(output()).contains("✗ No sensitive data: false");
    }

    @Test
    void reportsLogsThatCouldNotBeRead() {
        RuntimeLogs failing = (logGroup, since, limit) -> {
            throw new ResourceLookupException("Failed to query CloudWatch logs: The specified log group does not exist");
        };

        assertThat(validate(workingAgent(), failing))
            .containsExactly("Failed to query CloudWatch logs: The specified log group does not exist");
    }

    @Test
    void readsTheLogGroupTheRuntimeWritesTo() {
        var groups = new ArrayList<String>();
        RuntimeLogs recording = (logGroup, since, limit) -> {
            groups.add(logGroup);
            return HEALTHY_LOGS;
        };

        validate(workingAgent(), recording);

        assertThat(groups)
            .containsExactly("/aws/bedrock-agentcore/runtimes/order_management-abc123-DEFAULT");
    }

    @Test
    void readsOnlyWhatWasLoggedSinceTheInvocationStarted() {
        var since = new ArrayList<Instant>();
        var before = Instant.now();
        RuntimeLogs recording = (logGroup, start, limit) -> {
            since.add(start);
            return HEALTHY_LOGS;
        };

        validate(workingAgent(), recording);

        assertThat(since).singleElement()
            .satisfies(start -> assertThat(start).isBetween(before, Instant.now()));
    }

    @Test
    void opensSessionsLongEnoughForAgentCoreToAccept() {
        // AgentCore rejects a runtimeSessionId shorter than 33 characters -- an obvious name
        // such as test-order-<epoch> is 21, and every invocation would fail HTTP 400 whatever
        // the agent does. Each test also gets its own session.
        validate(workingAgent(), logging(HEALTHY_LOGS));

        assertThat(sessions).hasSize(2).doesNotHaveDuplicates().allSatisfy(sessionId -> assertThat(sessionId)
            .hasSizeGreaterThanOrEqualTo(33));
        assertThat(sessions.get(0)).startsWith("test-order-");
        assertThat(sessions.get(1)).startsWith("test-order-tools-");
    }

    @Test
    void namesEachSessionAfterWhatItIsFor() {
        assertThat(SubAgentValidator.sessionId("order")).startsWith("test-order-")
            .hasSizeGreaterThanOrEqualTo(33);
    }

    @Test
    void checksTheAnswersLengthOnlyForAnAgentWhoseScriptDoesSo() {
        var terse = List.of(answered(200, "{\"r\":1}"), answered(200, "{\"ok\":1}"));

        // The order management script never measures the answer, so a terse one passes.
        assertThat(validator(terse).validate(ExpectedSubAgent.ORDER_MANAGEMENT, target(), logging(HEALTHY_LOGS),
                Duration.ZERO)).isEmpty();
        assertThat(validator(terse).validate(ExpectedSubAgent.PERSONALIZATION, target(), logging(HEALTHY_LOGS),
                Duration.ZERO)).containsExactly("Response too short");
    }

    @Test
    void looksForLeakedCredentialsOnlyForAnAgentWhoseScriptDoesSo() {
        var leaky = logging(List.of("Invoked tool with header Authorization: Bearer eyJhbGciOi"));

        assertThat(validator(twoHealthyAnswers()).validate(ExpectedSubAgent.ORDER_MANAGEMENT, target(), leaky,
                Duration.ZERO)).containsExactly("Sensitive data found in logs");
        // The personalization script never looks, so the same logs fail nothing.
        // That it also prints no line about them is asserted where the console is not
        // shared with a run that does, in PersonalizationVerificationRunnerTest.
        assertThat(validator(twoHealthyAnswers()).validate(ExpectedSubAgent.PERSONALIZATION, target(), leaky,
                Duration.ZERO)).isEmpty();
    }

    @Test
    void namesEachAgentsSessionsAfterThatAgent() {
        validator(twoHealthyAnswers()).validate(ExpectedSubAgent.PERSONALIZATION, target(), logging(HEALTHY_LOGS),
                Duration.ZERO);

        assertThat(sessions).hasSize(2);
        assertThat(sessions.get(0)).startsWith("test-personalization-");
        assertThat(sessions.get(1)).startsWith("test-personalization-tools-");
    }

    @Test
    void takesTheRuntimeNameAfterTheLastSlashOfAnArn() {
        assertThat(InvocationTarget.runtimeNameIn(RUNTIME_ARN)).isEqualTo("order_management-abc123");
        assertThat(InvocationTarget.runtimeNameIn("order_management-abc123")).isEqualTo("order_management-abc123");
    }

    @Test
    void printsWhatItAskedAndWhereEvenWhenItPasses() {
        validate(workingAgent(), logging(HEALTHY_LOGS));

        assertThat(output()).contains("  Invoking Runtime endpoint: https://bedrock-agentcore.eu-west-1.amazonaws.com")
            .contains("  Prompt: Show me my recent orders")
            .contains("  Response status: 200")
            .contains("Waiting for logs to propagate...")
            .contains("Querying logs from: /aws/bedrock-agentcore/runtimes/order_management-abc123-DEFAULT");
    }
}
