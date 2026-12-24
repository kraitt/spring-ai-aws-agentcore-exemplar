package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.ConfigNotFoundException;
import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig.TestUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SetupConfigReaderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final SetupConfigReader reader = new SetupConfigReader(objectMapper);

    @TempDir
    private Path tempDir;

    private Path configFile(String json) throws IOException {
        return Files.writeString(tempDir.resolve("test-config.json"), json);
    }

    @Test
    void readsBackWhatTheWriterWrote() throws IOException {
        var harvested = SetupConfig
            .of("eu-west-1",
                    Map.of(StackOutput.COGNITO_USER_POOL, "eu-west-1_abc123", StackOutput.COGNITO_CLIENT, "client-1"))
            .withTestUser(new TestUser("a@example.com", "c001", "pw"));
        var written = new SetupConfigWriter(objectMapper).write(harvested, tempDir.resolve("test-config.json"));

        var config = reader.read(written);

        assertThat(config.awsRegion()).isEqualTo("eu-west-1");
        assertThat(config.value(StackOutput.COGNITO_USER_POOL)).contains("eu-west-1_abc123");
        assertThat(config.value(StackOutput.COGNITO_CLIENT)).contains("client-1");
        assertThat(config.testUser().email()).isEqualTo("a@example.com");
        assertThat(config.testUser().customerId()).isEqualTo("c001");
    }

    @Test
    void ignoresFieldsNoStackOutputClaims() throws IOException {
        var source = configFile("""
                {
                  "aws_region": "eu-west-1",
                  "cognito_user_pool_id": "eu-west-1_abc123",
                  "added_by_some_other_tool": "value"
                }""");

        var config = reader.read(source);

        assertThat(config.awsRegion()).isEqualTo("eu-west-1");
        assertThat(config.value(StackOutput.COGNITO_USER_POOL)).contains("eu-west-1_abc123");
    }

    @Test
    void treatsABlankValueAsAbsent() throws IOException {
        var source = configFile("""
                {"aws_region": "eu-west-1", "cognito_client_id": "   "}""");

        assertThat(reader.read(source).value(StackOutput.COGNITO_CLIENT)).isEmpty();
    }

    @Test
    void readsAConfigurationWithNoTestUser() throws IOException {
        var source = configFile("""
                {"aws_region": "eu-west-1"}""");

        assertThat(reader.read(source).testUser()).isNull();
    }

    @Test
    void reportsAMissingRegionAsAbsentRatherThanFailing() throws IOException {
        var source = configFile("{}");

        assertThat(reader.read(source).awsRegion()).isNull();
    }

    @Test
    void namesTheSetupModeWhenTheFileIsAbsent() {
        assertThatThrownBy(() -> reader.read(tempDir.resolve("absent.json")))
            .isInstanceOf(ConfigNotFoundException.class)
            .hasMessageContaining("absent.json")
            .hasMessageContaining("--setup");
    }

    @Test
    void rejectsAFileThatIsNotJson() throws IOException {
        var source = configFile("not json at all");

        assertThatThrownBy(() -> reader.read(source)).isInstanceOf(ConfigNotFoundException.class)
            .hasMessageContaining("Failed to load configuration");
    }
}
