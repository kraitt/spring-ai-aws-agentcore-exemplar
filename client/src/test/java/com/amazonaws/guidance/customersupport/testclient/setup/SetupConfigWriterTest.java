package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig.TestUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SetupConfigWriterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final SetupConfigWriter writer = new SetupConfigWriter(objectMapper);

    @TempDir
    private Path tempDir;

    private static SetupConfig config() {
        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        outputs.put(StackOutput.SUPERVISOR_RUNTIME, "arn:supervisor");
        return SetupConfig.of("eu-west-1", outputs).withTestUser(new TestUser("a@example.com", "cust001", "pw"));
    }

    @Test
    void writesTheDocumentTheChecksCanReadBack() throws IOException {
        var destination = writer.write(config(), tempDir.resolve("test-config.json"));

        var parsed = objectMapper.readTree(Files.readString(destination));
        assertThat(parsed.path("aws_region").asText()).isEqualTo("eu-west-1");
        assertThat(parsed.path("supervisor_runtime_arn").asText()).isEqualTo("arn:supervisor");
        assertThat(parsed.path("test_user").path("username").asText()).isEqualTo("a@example.com");
        assertThat(parsed.path("test_user").path("customer_id").asText()).isEqualTo("cust001");
    }

    @Test
    void indentsTwoSpacesAsJsonDumpDoes() throws IOException {
        var destination = writer.write(config(), tempDir.resolve("test-config.json"));

        assertThat(Files.readString(destination)).contains("\n  \"aws_region\" : \"eu-west-1\"");
    }

    @Test
    void createsTheDirectoryTheConfigurationIsWrittenInto() {
        var destination = writer.write(config(), tempDir.resolve("nested/scripts/test-config.json"));

        assertThat(destination).exists();
    }

    @Test
    void writesToTheWorkingDirectoryWhenTheDestinationHasNoParent() {
        var destination = Path.of("setup-config-writer-test.json");
        try {
            assertThat(writer.write(config(), destination)).exists();
        }
        finally {
            destination.toFile().delete();
        }
    }

    @Test
    void explainsWhereItCouldNotWrite() throws IOException {
        // A file where a directory is needed: creating the parent fails, not the write.
        var blocked = Files.createFile(tempDir.resolve("blocked"));

        assertThatThrownBy(() -> writer.write(config(), blocked.resolve("test-config.json")))
            .isInstanceOf(SetupException.class)
            .hasMessageContaining("test-config.json");
    }
}
