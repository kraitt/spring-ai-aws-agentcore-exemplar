package com.amazonaws.guidance.customersupport.testclient.setup;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StackOutputCollectorTest {

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final StackOutputCollector collector = new StackOutputCollector(
            new SetupReporter(new PrintStream(console, true, StandardCharsets.UTF_8)));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    @Test
    void mapsEachStackOutputOntoItsConfigKey() {
        StackOutputSource source = stackName -> switch (stackName) {
            case "CustomerSupportAssistantStack" -> Map.of("SupervisorAgentRuntimeArn", "arn:supervisor", "MemoryId",
                    "mem-123");
            case "KnowledgeBaseStack" -> Map.of("PersonalizationKnowledgeBaseId", "kb-1");
            default -> Map.of();
        };

        var config = collector.collect(source, "eu-west-1");

        assertThat(config.awsRegion()).isEqualTo("eu-west-1");
        assertThat(config.value(StackOutput.SUPERVISOR_RUNTIME)).contains("arn:supervisor");
        assertThat(config.value(StackOutput.MEMORY)).contains("mem-123");
        assertThat(config.value(StackOutput.PERSONALIZATION_KNOWLEDGE_BASE)).contains("kb-1");
        assertThat(config.value(StackOutput.COGNITO_CLIENT)).isEmpty();
    }

    @Test
    void readsTheSameOutputNameFromEachStackThatDeclaresIt() {
        StackOutputSource source = stackName -> Map.of("GatewayId", "gw-for-" + stackName);

        var config = collector.collect(source, "eu-west-1");

        assertThat(config.value(StackOutput.ORDER_MANAGEMENT_GATEWAY)).contains("gw-for-OrderManagementAgentStack");
        assertThat(config.value(StackOutput.TROUBLESHOOTING_GATEWAY)).contains("gw-for-TroubleshootingAgentStack");
    }

    @Test
    void describesEachStackOnlyOnceHoweverManyOutputsItSupplies() {
        var queried = new ArrayList<String>();
        StackOutputSource source = stackName -> {
            queried.add(stackName);
            return Map.of();
        };

        collector.collect(source, "eu-west-1");

        assertThat(queried).doesNotHaveDuplicates()
            .containsExactly("CustomerSupportAssistantStack", "OrderManagementAgentStack", "PersonalizationAgentStack",
                    "ProductRecommendationAgentStack", "TroubleshootingAgentStack", "BrowserAgentStack",
                    "KnowledgeBaseStack");
    }

    @Test
    void keepsCollectingWhenAStackCannotBeRead() {
        StackOutputSource source = stackName -> {
            if ("CustomerSupportAssistantStack".equals(stackName)) {
                throw new SetupException("Stack CustomerSupportAssistantStack does not exist");
            }
            return Map.of("GatewayId", "gw-1");
        };

        var config = collector.collect(source, "eu-west-1");

        assertThat(config.value(StackOutput.SUPERVISOR_RUNTIME)).isEmpty();
        assertThat(config.value(StackOutput.ORDER_MANAGEMENT_GATEWAY)).contains("gw-1");
        assertThat(output()).contains("⚠ Warning: Could not extract outputs from CustomerSupportAssistantStack")
            .contains("does not exist");
    }

    @Test
    void ignoresAnOutputThatIsPresentButBlank() {
        StackOutputSource source = stackName -> Map.of("MemoryId", "   ");

        assertThat(collector.collect(source, "eu-west-1").value(StackOutput.MEMORY)).isEmpty();
    }

    @Test
    void reportsEachOutputItFinds() {
        StackOutputSource source = stackName -> Map.of("MemoryId", "mem-123");

        collector.collect(source, "eu-west-1");

        assertThat(output()).contains("Extracting stack outputs...").contains("✓ memory_id: mem-123");
    }

    @Test
    void elidesOnlyValuesLongerThanThePreview() {
        var arn = "arn:aws:bedrock-agentcore:eu-west-1:123456789012:runtime/customer_support_supervisor-a1B2c3D4e5";
        StackOutputSource source = stackName -> Map.of("SupervisorAgentRuntimeArn", arn, "MemoryId", "mem-123");

        collector.collect(source, "eu-west-1");

        assertThat(output()).contains("✓ supervisor_runtime_arn: " + arn.substring(0, 50) + "...")
            .contains("✓ memory_id: mem-123" + System.lineSeparator());
    }
}
