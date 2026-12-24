package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.ConfigNotFoundException;
import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;

/**
 * Reads back the {@code test-config.json} the setup mode writes, so a later check can work
 * from the file the setup step produced.
 *
 * <p>
 * Fields it does not recognise are ignored rather than rejected: the file is shared across
 * every mode, and a key one of them adds should not stop a check that does not need it.
 * Nothing here validates; {@link SetupConfig#missingFields()} and each check report what they
 * find absent, which keeps the reader from failing a run over a field the caller never wanted.
 */
@Component
public class SetupConfigReader {

    private final ObjectMapper objectMapper;

    public SetupConfigReader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @param source the file to read
     * @return the configuration it holds
     * @throws ConfigNotFoundException when the file is absent or cannot be parsed; the message
     * names the setup mode, since a missing file almost always means it was never run
     */
    public SetupConfig read(Path source) {
        if (!Files.isRegularFile(source)) {
            throw new ConfigNotFoundException("""
                    Configuration file not found: %s

                    Run setup first:
                      java -jar client/target/client-1.0.0.jar --setup""".formatted(source));
        }
        JsonNode document;
        try {
            document = objectMapper.readTree(Files.readString(source));
        }
        catch (IOException ex) {
            throw new ConfigNotFoundException("Failed to load configuration from " + source, ex);
        }

        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        for (StackOutput output : StackOutput.values()) {
            var value = text(document, output.configKey());
            if (value != null) {
                outputs.put(output, value);
            }
        }
        return new SetupConfig(text(document, "aws_region"), outputs, testUser(document.path("test_user")));
    }

    /**
     * @param user the {@code test_user} object, missing when the setup step could not resolve
     * one
     * @return the user it describes, null when there is none
     */
    private static TestUsersConfig.TestUser testUser(JsonNode user) {
        if (!user.isObject()) {
            return null;
        }
        return new TestUsersConfig.TestUser(text(user, "username"), text(user, "customer_id"),
                text(user, "password"));
    }

    /** @return the field's text, null when it is absent, not textual, or blank */
    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        return value.isTextual() && !value.textValue().isBlank() ? value.textValue() : null;
    }
}
