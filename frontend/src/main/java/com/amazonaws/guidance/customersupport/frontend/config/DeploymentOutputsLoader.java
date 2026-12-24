package com.amazonaws.guidance.customersupport.frontend.config;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Reads {@code deployment-outputs.json} -- the file the deployment already writes -- for the
 * region, app client and runtime ARN this application addresses.
 *
 * <p>
 * Nothing is hardcoded and nothing is defaulted: a value that is absent is reported rather than
 * guessed, because every plausible guess produces a failure much further from its cause.
 */
public class DeploymentOutputsLoader {

    /** The stack the supervisor, the user pool and its app client are all deployed by. */
    private static final String STACK = "CustomerSupportAssistantStack";

    private final ObjectMapper objectMapper;

    public DeploymentOutputsLoader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @param source the outputs file to read
     * @return the values it carries
     * @throws ConfigurationException when the file is absent or unreadable, or when any of the
     * three required values is missing. The message names the file, and in the second case the key, since
     * "configuration is wrong" is only useful alongside which part of it
     */
    public DeploymentOutputs load(Path source) {
        if (!Files.isRegularFile(source)) {
            throw new ConfigurationException("""
                    Deployment outputs not found: %s

                    Deploy the guidance first, or point the application at an existing file:
                      --frontend.deployment-outputs=/path/to/deployment-outputs.json"""
                    .formatted(source.toAbsolutePath()));
        }

        JsonNode document;
        try {
            document = objectMapper.readTree(Files.readString(source));
        }
        catch (IOException | JacksonException ex) {
            throw new ConfigurationException("Failed to read deployment outputs from " + source.toAbsolutePath(), ex);
        }

        var stack = document.path("stacks").path(STACK);
        return new DeploymentOutputs(required(document.path("region"), source, "region"),
                required(stack.path("userPoolClientId"), source, "stacks.%s.userPoolClientId".formatted(STACK)),
                required(stack.path("supervisorRuntimeArn"), source, "stacks.%s.supervisorRuntimeArn".formatted(STACK)),
                optional(stack.path("memoryId")), optional(stack.path("supervisorModelId")),
                optional(stack.path("agentModelId")));
    }

    /**
     * @param node the value found at the key, possibly missing
     * @return the text the node holds, empty when it is absent or blank
     * <p>
     * The counterpart to {@link #required}: a capability the application does without rather
     * than a value it cannot start without. Blank is folded into empty for the same reason as
     * above -- it is what a half-finished deployment leaves behind.
     */
    private static Optional<String> optional(JsonNode node) {
        var value = node.stringValue(null);
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(value);
    }

    /**
     * @param node the value found at {@code key}, possibly missing
     * @param source the file being read, named in the failure
     * @param key the dotted path, named in the failure
     * @return the text the node holds
     * @throws ConfigurationException when the node is absent, not a string, or blank. A blank
     * value is treated as absent: it is what a half-finished deployment leaves behind, and it
     * would otherwise fail later as an unexplained 404 from the runtime
     */
    private static String required(JsonNode node, Path source, String key) {
        var value = node.stringValue(null);
        if (value == null || value.isBlank()) {
            throw new ConfigurationException(
                    "Deployment outputs at %s carry no %s".formatted(source.toAbsolutePath(), key));
        }
        return value;
    }

}
