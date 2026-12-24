package com.amazonaws.guidance.customersupport.supervisor.agent;

import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.autoconfigure.AgentCoreAutoConfiguration;
import org.springaicommunity.agentcore.controller.AgentCoreInvocationsController;
import org.springaicommunity.agentcore.service.AgentCoreMethodRegistry;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Covers the two failures that only happen when the context is built, and that no unit test
 * would notice: the {@code @AgentCoreInvocation} method not being found, and the frame encoder
 * being given the wrong {@code ObjectMapper}.
 */
class SupervisorInvocationsWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, AgentCoreAutoConfiguration.class))
            .withUserConfiguration(TestConfiguration.class);

    /**
     * The starter finds the annotated method with a {@code BeanPostProcessor} and files it in
     * its registry, and its own controller serves {@code /invocations} on top of that. Both
     * halves are asserted here because neither is visible from the annotated class: if the
     * scanner ever stops seeing the method -- a proxied bean, a moved annotation -- the
     * application still starts, {@code /ping} still answers, and every invocation fails with
     * "No @AgentCoreInvocation method found".
     */
    @Test
    void registersTheAnnotatedMethodAsTheRuntimesEntryPoint() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(AgentCoreInvocationsController.class);

            var registry = context.getBean(AgentCoreMethodRegistry.class);
            assertThat(registry.hasAgentMethod()).isTrue();
            assertThat(registry.getAgentBean()).isSameAs(context.getBean(SupervisorInvocations.class));
            assertThat(registry.getAgentMethod().getName()).isEqualTo("invoke");
        });
    }

    /**
     * Spring Boot 4.1 autoconfigures the {@code ObjectMapper} bean from Jackson 3, while
     * Jackson 2 is also on the classpath. This proves the Jackson 3 mapper bean is the one
     * actually present and that the component graph resolves against it: the context starts
     * and the encoder is constructed from the autoconfigured mapper.
     */
    @Test
    void givesTheFrameEncoderAnObjectMapperItCanBeInjectedWith() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ConverseEventStream.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class TestConfiguration {

        /** Mocked: this test is about wiring, and the agent needs AWS clients to build. */
        @Bean
        SupervisorAgent supervisorAgent() {
            return mock(SupervisorAgent.class);
        }

        @Bean
        ConverseEventStream converseEventStream(tools.jackson.databind.ObjectMapper objectMapper) {
            return new ConverseEventStream(objectMapper);
        }

        @Bean
        com.amazonaws.guidance.customersupport.supervisor.tools.ScreenshotRelay screenshotRelay() {
            return new com.amazonaws.guidance.customersupport.supervisor.tools.ScreenshotRelay();
        }

        @Bean
        SupervisorInvocations supervisorInvocations(SupervisorAgent agent, ConverseEventStream eventStream,
                com.amazonaws.guidance.customersupport.supervisor.tools.ScreenshotRelay screenshots) {
            return new SupervisorInvocations(agent, eventStream, screenshots);
        }

    }

}
