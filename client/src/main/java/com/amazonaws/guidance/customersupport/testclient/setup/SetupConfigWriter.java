package com.amazonaws.guidance.customersupport.testclient.setup;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes the collected configuration to {@code test-config.json}, two-space indented so the
 * file stays readable and diffable by hand.
 */
@Component
public class SetupConfigWriter {

    private final ObjectWriter writer;

    public SetupConfigWriter(ObjectMapper objectMapper) {
        this.writer = objectMapper.writerWithDefaultPrettyPrinter();
    }

    /**
     * @param config the configuration to write
     * @param destination the file to write, whose parent directories are created if absent
     * @return the destination, for reporting
     * @throws SetupException when the file cannot be written
     */
    public Path write(SetupConfig config, Path destination) {
        try {
            var parent = destination.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(destination, writer.writeValueAsString(config.toDocument()), StandardCharsets.UTF_8);
            return destination;
        }
        catch (IOException ex) {
            throw new SetupException("Failed to write configuration to " + destination, ex);
        }
    }
}
