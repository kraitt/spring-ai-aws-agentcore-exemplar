package com.amazonaws.guidance.customersupport.browser;

import com.amazonaws.guidance.customersupport.browser.agent.BrowserAgentController;
import com.amazonaws.guidance.customersupport.browser.prompt.SystemPrompt;
import com.microsoft.playwright.Playwright;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.artifacts.ArtifactStore;
import org.springaicommunity.agentcore.browser.AgentCoreBrowserAutoConfiguration;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreServiceClientConfiguration;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Covers what only shows up once the context is built: that the AgentCore Browser module
 * actually contributes the two beans this agent is written against, and that the controller
 * can be built from them.
 *
 * <p>
 * None of this is visible to a unit test. The controller takes a {@code ToolCallbackProvider}
 * and an {@code ArtifactStore} that nothing in this module declares - both come from the
 * library's autoconfiguration - so a renamed bean, a condition that stops matching or a second
 * candidate for either type would leave the agent failing to start while every test here still
 * passed.
 *
 * <p>
 * The two beans that would reach out of the process are supplied ahead of the
 * autoconfiguration, which declares every bean {@code @ConditionalOnMissingBean} and so stands
 * down for them. {@code Playwright} matters most: the library marks it {@code @Lazy}, but the
 * browser client injects it by constructor, so a real one would spawn its Node driver as this
 * context starts.
 */
class BrowserToolWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentCoreBrowserAutoConfiguration.class))
            .withBean(Playwright.class, () -> mock(Playwright.class))
            .withBean(BedrockAgentCoreClient.class, BrowserToolWiringTest::regionAwareClient)
            .withBean(AwsCredentialsProvider.class,
                    () -> StaticCredentialsProvider.create(AwsBasicCredentials.create("access", "secret")))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(SystemPrompt.class, () -> () -> "the deployed instructions")
            .withBean(ChatClient.Builder.class, () -> ChatClient.builder(mock(ChatModel.class)));

    /**
     * The browser client reads its region off the SDK client it is given rather than from a
     * property, so a bare mock fails the context on a null service configuration. That is
     * worth knowing about the library, and it is why the deployed runtime needs {@code
     * AWS_REGION} set for the browser session to be started in the right place.
     */
    private static BedrockAgentCoreClient regionAwareClient() {
        var client = mock(BedrockAgentCoreClient.class);
        when(client.serviceClientConfiguration())
                .thenReturn(BedrockAgentCoreServiceClientConfiguration.builder().region(Region.EU_WEST_1).build());
        return client;
    }

    @Test
    void advertisesTheScreenshotToolTheAgentReliesOn() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(toolNames(context.getBean("browserToolCallbackProvider", ToolCallbackProvider.class)))
                    .contains("takeScreenshot", "browseUrl");
        });
    }

    /**
     * The store the screenshot is parked in between the tool returning and the controller
     * answering. Nothing in this module declares it, and there is no unit test that would
     * notice it going missing.
     */
    @Test
    void contributesTheArtifactStoreTheScreenshotIsParkedIn() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ArtifactStore.class);
        });
    }

    /** The whole point of the two beans above: a controller that can be constructed. */
    @Test
    void buildsTheControllerFromWhatTheModuleContributes() {
        runner.withUserConfiguration(BrowserAgentController.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(BrowserAgentController.class);
        });
    }

    private static String[] toolNames(ToolCallbackProvider provider) {
        return Arrays.stream(provider.getToolCallbacks())
                .map(ToolCallback::getToolDefinition)
                .map(definition -> definition.name())
                .toArray(String[]::new);
    }
}
