package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class StackValidatorTest {

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final StackValidator validator = new StackValidator(
            new StackReporter(new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8))));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return a reader answering as a fully deployed environment would */
    private static StackDescriptions healthy() {
        return stackName -> Optional.of("UPDATE_COMPLETE");
    }

    /** @return a reader answering as a healthy environment would, the named stack aside */
    private static StackDescriptions healthyExcept(String stackName, Function<String, Optional<String>> answer) {
        return name -> stackName.equals(name) ? answer.apply(name) : Optional.of("UPDATE_COMPLETE");
    }

    @Test
    void passesAnEnvironmentWhereEveryStackDeployed() {
        var issues = validator.validate(healthy());

        assertThat(issues).isEmpty();
        assertThat(output()).contains("  CustomerSupportAssistantStack: UPDATE_COMPLETE")
            .contains("  OrderManagementAgentStack: UPDATE_COMPLETE")
            .contains("  PersonalizationAgentStack: UPDATE_COMPLETE")
            .contains("  ProductRecommendationAgentStack: UPDATE_COMPLETE")
            .contains("  TroubleshootingAgentStack: UPDATE_COMPLETE")
            .contains("  KnowledgeBaseStack: UPDATE_COMPLETE");
    }

    @Test
    void acceptsAFreshlyCreatedStack() {
        StackDescriptions created = stackName -> Optional.of("CREATE_COMPLETE");

        assertThat(validator.validate(created)).isEmpty();
    }

    @Test
    void failsAStackThatIsNotInASuccessfulStatus() {
        var rollingBack = healthyExcept("OrderManagementAgentStack", name -> Optional.of("UPDATE_ROLLBACK_COMPLETE"));

        var issues = validator.validate(rollingBack);

        // A rolled back stack is intact but running the previous revision, so the deployment
        // it was meant to apply did not happen.
        assertThat(issues)
            .containsExactly("OrderManagementAgentStack is not in successful status: UPDATE_ROLLBACK_COMPLETE");
        assertThat(output()).contains("  OrderManagementAgentStack: UPDATE_ROLLBACK_COMPLETE");
    }

    @Test
    void failsAStackThatWasNeverDeployed() {
        var absent = healthyExcept("KnowledgeBaseStack", name -> Optional.empty());

        assertThat(validator.validate(absent)).containsExactly("KnowledgeBaseStack does not exist");
    }

    @Test
    void reportsAStackThatCouldNotBeDescribed() {
        var failing = healthyExcept("PersonalizationAgentStack", name -> {
            throw new ResourceLookupException("User is not authorized to perform: cloudformation:DescribeStacks");
        });

        assertThat(validator.validate(failing)).containsExactly(
                "Failed to check PersonalizationAgentStack: "
                        + "User is not authorized to perform: cloudformation:DescribeStacks");
    }

    @Test
    void keepsCheckingTheOtherStacksAfterOneFails() {
        StackDescriptions twoBroken = stackName -> switch (stackName) {
            case "CustomerSupportAssistantStack" -> Optional.empty();
            case "TroubleshootingAgentStack" -> Optional.of("ROLLBACK_COMPLETE");
            default -> Optional.of("UPDATE_COMPLETE");
        };

        var issues = validator.validate(twoBroken);

        assertThat(issues).containsExactly("CustomerSupportAssistantStack does not exist",
                "TroubleshootingAgentStack is not in successful status: ROLLBACK_COMPLETE");
        assertThat(output()).contains("  OrderManagementAgentStack: UPDATE_COMPLETE");
    }

    @Test
    void checksEveryStackTheHarnessKnowsAboutExactlyOnce() {
        var described = new ArrayList<String>();
        StackDescriptions recording = stackName -> {
            described.add(stackName);
            return Optional.of("UPDATE_COMPLETE");
        };

        validator.validate(recording);

        assertThat(described).isEqualTo(StackOutput.stackNames()).doesNotHaveDuplicates();
    }

    @Test
    void coversTheStacksAHandKeptListWouldMiss() {
        // The point of taking the list from StackOutput rather than hardcoding one: these
        // three back the product, troubleshooting and browser agents and are the easiest to
        // leave out. The browser stack is the newest and contributes only a runtime, so a
        // hand-kept list would miss it entirely.
        assertThat(StackOutput.stackNames())
            .contains("ProductRecommendationAgentStack", "TroubleshootingAgentStack", "BrowserAgentStack")
            .hasSize(7);
    }
}
