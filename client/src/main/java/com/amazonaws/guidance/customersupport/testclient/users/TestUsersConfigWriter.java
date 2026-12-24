package com.amazonaws.guidance.customersupport.testclient.users;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes {@code test-users-config-<region>.json}, in the two-space indented form
 * {@code json.dump(config, f, indent=2)} produces.
 *
 * <p>
 * The shape is {@link TestUsersConfig}'s -- the same record every other mode reads the file back
 * through, so the writer and the readers cannot disagree about a field name.
 */
@Component
public class TestUsersConfigWriter {

    private final ObjectWriter writer;

    public TestUsersConfigWriter(ObjectMapper objectMapper) {
        this.writer = objectMapper.writerWithDefaultPrettyPrinter();
    }

    /**
     * @param config the configuration to write
     * @param destination the file to write, whose parent directories are created if absent
     * @return the destination, for reporting
     * @throws SetupException when the file cannot be written
     */
    public Path write(TestUsersConfig config, Path destination) {
        try {
            var parent = destination.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(destination, writer.writeValueAsString(config), StandardCharsets.UTF_8);
            return destination;
        }
        catch (IOException ex) {
            throw new SetupException("Failed to write configuration to " + destination, ex);
        }
    }
}
