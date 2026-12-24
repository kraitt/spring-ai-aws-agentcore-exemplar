package com.amazonaws.guidance.customersupport.testclient.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestConfigLoaderTest {

    private final TestConfigLoader loader = new TestConfigLoader(new ObjectMapper(), new DefaultResourceLoader());

    @Test
    void readsTheSnakeCaseFieldsTheSetupScriptWrites() {
        var config = loader.load("classpath:fixtures/test_users_config-full.json");

        assertThat(config.region()).isEqualTo("eu-west-1");
        assertThat(config.profile()).isEqualTo("sandbox");
        assertThat(config.userPoolId()).isEqualTo("eu-west-1_abc123");
        assertThat(config.clientId()).isEqualTo("client-abc");
        assertThat(config.runtimeArn())
                .isEqualTo("arn:aws:bedrock-agentcore:eu-west-1:111122223333:runtime/supervisor-xyz");
        assertThat(config.users()).hasSize(2);
        assertThat(config.users().getFirst().email()).isEqualTo("a@example.com");
        assertThat(config.users().getFirst().customerId()).isEqualTo("c001");
        assertThat(config.users().getFirst().password()).isEqualTo("pw1");
    }

    @Test
    void readsAnUnprefixedLocationFromTheClasspath() {
        assertThat(loader.load("fixtures/test_users_config-full.json").region()).isEqualTo("eu-west-1");
    }

    @Test
    void ignoresFieldsTheHarnessDoesNotUse() {
        assertThat(loader.load("classpath:fixtures/test_users_config-unknown-fields.json").region())
                .isEqualTo("eu-west-1");
    }

    @Test
    void explainsHowToCreateAMissingConfig() {
        assertThatThrownBy(() -> loader.load("classpath:fixtures/absent.json"))
                .isInstanceOf(ConfigNotFoundException.class)
                .hasMessageContaining("absent.json")
                .hasMessageContaining("--setup-test-users");
    }

    @Test
    void namesTheDefaultConfigAfterTheRegion() {
        assertThat(TestConfigLoader.defaultConfigLocation("eu-west-1"))
                .isEqualTo("file:" + RepositoryRoot.resolve("scripts/test-users-config-eu-west-1.json"));
    }

    @Test
    void anchorsTheDefaultConfigAtTheRepositoryRootRatherThanTheWorkingDirectory() {
        // The regression: tests run from the client module, so a working-directory-relative
        // default names client/scripts, where the file has never been.
        var root = RepositoryRoot.find().orElseThrow();

        assertThat(TestConfigLoader.defaultConfigLocation("eu-west-1"))
                .isEqualTo("file:" + root.resolve("scripts/test-users-config-eu-west-1.json"))
                .doesNotContain("client/scripts");
    }
}
