package com.amazonaws.guidance.customersupport.testclient;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.StructureVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.CognitoVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.GatewayVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.KnowledgeBaseVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.MemoryVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.RuntimeVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.StackVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.delegation.OrderDelegationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.describe.ResourceDescriptionRunner;
import com.amazonaws.guidance.customersupport.testclient.delegation.PersonalizationDelegationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.delegation.ProductDelegationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.delegation.TroubleshootingDelegationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.invoke.RuntimeInvoker;
import com.amazonaws.guidance.customersupport.testclient.propagation.ContextPropagationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.setup.ConfigVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupRunner;
import com.amazonaws.guidance.customersupport.testclient.subagent.OrderManagementVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.supervisor.SupervisorBasicVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.subagent.PersonalizationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.subagent.ProductRecommendationVerificationRunner;
import com.amazonaws.guidance.customersupport.testclient.subagent.TroubleshootingVerificationRunner;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the wiring the unit tests cannot see: every other test builds its collaborators by
 * hand, so nothing else would notice a bean the container cannot supply.
 */
class TestClientConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(RestClient.Builder.class, RestClient::builder)
            .withUserConfiguration(TestClientConfiguration.class);

    @Test
    void suppliesTheObjectMapperThatTheLoaderAndParserInject() {
        // Spring Boot 4.1 autoconfigures a Jackson 3 mapper (tools.jackson.databind), which
        // does not satisfy the Jackson 2 type this module is written against.
        contextRunner.run(context -> assertThat(context).hasSingleBean(ObjectMapper.class));
    }

    @Test
    void suppliesTheRestClientThatTheInvokerUses() {
        contextRunner.run(context -> assertThat(context).hasSingleBean(RestClient.class));
    }

    @Test
    void wiresTheSetupModeFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(SetupRunner.class));
    }

    @Test
    void wiresTheCognitoCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(CognitoVerificationRunner.class));
    }

    @Test
    void wiresTheGatewayCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(GatewayVerificationRunner.class));
    }

    @Test
    void wiresTheKnowledgeBaseCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(KnowledgeBaseVerificationRunner.class));
    }

    @Test
    void wiresTheMemoryCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(MemoryVerificationRunner.class));
    }

    @Test
    void wiresTheRuntimeCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(RuntimeVerificationRunner.class));
    }

    @Test
    void wiresTheStackCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(StackVerificationRunner.class));
    }

    @Test
    void wiresTheOrderManagementCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(OrderManagementVerificationRunner.class));
    }

    @Test
    void wiresThePersonalizationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(PersonalizationVerificationRunner.class));
    }

    @Test
    void wiresTheProductRecommendationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(ProductRecommendationVerificationRunner.class));
    }

    @Test
    void wiresTheTroubleshootingCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(TroubleshootingVerificationRunner.class));
    }

    @Test
    void wiresTheOrderDelegationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(OrderDelegationVerificationRunner.class));
    }

    @Test
    void wiresThePersonalizationDelegationCheckFromTheComponentsItScans() {
        scanned()
            .run(context -> assertThat(context).hasSingleBean(PersonalizationDelegationVerificationRunner.class));
    }

    @Test
    void wiresTheProductDelegationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(ProductDelegationVerificationRunner.class));
    }

    @Test
    void wiresTheTroubleshootingDelegationCheckFromTheComponentsItScans() {
        scanned()
            .run(context -> assertThat(context).hasSingleBean(TroubleshootingDelegationVerificationRunner.class));
    }

    @Test
    void wiresTheSupervisorBasicCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(SupervisorBasicVerificationRunner.class));
    }

    @Test
    void wiresTheAuthenticationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(AuthenticationVerificationRunner.class));
    }

    @Test
    void wiresTheResourceDescriptionModeFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(ResourceDescriptionRunner.class));
    }

    @Test
    void wiresTheContextPropagationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(ContextPropagationVerificationRunner.class));
    }

    @Test
    void wiresTheStructureCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(StructureVerificationRunner.class));
    }

    @Test
    void wiresTheConfigurationCheckFromTheComponentsItScans() {
        scanned().run(context -> assertThat(context).hasSingleBean(ConfigVerificationRunner.class));
    }

    private ApplicationContextRunner scanned() {
        return contextRunner.withBean(ApplicationArguments.class, DefaultApplicationArguments::new)
            .withUserConfiguration(ScannedComponents.class);
    }

    /**
     * Stands in for {@code @SpringBootApplication}'s scan, so the mode beans are constructed
     * the way the container will construct them rather than by hand.
     */
    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = { SetupRunner.class, TestConfigLoader.class,
            CognitoVerificationRunner.class, CheckReporter.class, OrderManagementVerificationRunner.class,
            OrderDelegationVerificationRunner.class, SupervisorBasicVerificationRunner.class, RuntimeInvoker.class,
            AuthenticationVerificationRunner.class, ResourceDescriptionRunner.class,
            ContextPropagationVerificationRunner.class })
    static class ScannedComponents {

    }
}
