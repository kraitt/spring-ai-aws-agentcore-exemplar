package com.amazonaws.guidance.customersupport.testclient.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** Finds and parses the test user configuration. */
@Component
public class TestConfigLoader {

    private final ObjectMapper objectMapper;

    private final ResourceLoader resourceLoader;

    public TestConfigLoader(ObjectMapper objectMapper, ResourceLoader resourceLoader) {
        this.objectMapper = objectMapper;
        this.resourceLoader = resourceLoader;
    }

    /**
     * The file {@code --setup-test-users} writes for a given region.
     * <p>
     * A {@code file:} location rather than a classpath one, and named relative to the repository
     * root as every other default path here is: the file is the single copy, so a run right
     * after {@code ./scripts/setup-users.sh} reads the customers it just created without the
     * jar being rebuilt. {@link RepositoryRoot} then anchors it at the root the run belongs to,
     * so the reading modes work from any directory rather than only from the root itself.
     * @param region the region the stack is deployed in
     * @return the default configuration location
     */
    public static String defaultConfigLocation(String region) {
        return "file:" + RepositoryRoot.resolve("scripts/test-users-config-" + region + ".json");
    }

    /**
     * @param location a Spring resource location; an unprefixed value is read from the
     * classpath, so {@code file:} is needed to read one from disk
     * @return the parsed configuration
     * @throws ConfigNotFoundException when the resource is absent or cannot be parsed; the
     * message names the setup script, since a missing configuration almost always means it was
     * never run
     */
    public TestUsersConfig load(String location) {
        var resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            throw new ConfigNotFoundException(
                    """
                            Configuration not found: %s

                            Run --setup-test-users first, from the repository root:
                              ./scripts/setup-users.sh --password '<password>'"""
                        .formatted(location));
        }
        try (var stream = resource.getInputStream()) {
            return objectMapper.readValue(stream, TestUsersConfig.class);
        }
        catch (IOException ex) {
            throw new ConfigNotFoundException("Failed to load configuration from " + location, ex);
        }
    }
}
