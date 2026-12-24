package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The contents of {@code scripts/test-config.json}: everything the setup step
 * harvested from CloudFormation, plus the test user the integration tests sign in as.
 *
 * @param awsRegion the region the stacks were queried in
 * @param outputs the outputs that were found; absent ones are simply not present
 * @param testUser the user the tests authenticate with, null until one is resolved
 */
public record SetupConfig(String awsRegion, Map<StackOutput, String> outputs, TestUsersConfig.TestUser testUser) {

    public SetupConfig {
        // EnumMap's copy constructor rejects an empty non-EnumMap, since it cannot infer the
        // key type from one, so an empty map is special-cased rather than copied.
        outputs = outputs.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(outputs));
    }

    public static SetupConfig of(String awsRegion, Map<StackOutput, String> outputs) {
        return new SetupConfig(awsRegion, outputs, null);
    }

    public SetupConfig withTestUser(TestUsersConfig.TestUser user) {
        return new SetupConfig(awsRegion, outputs, user);
    }

    public Optional<String> value(StackOutput output) {
        return Optional.ofNullable(outputs.get(output)).filter(value -> !value.isBlank());
    }

    /**
     * @return the JSON document to write, in the snake_case shape every mode that reads it
     * back expects
     */
    public Map<String, Object> toDocument() {
        var document = new LinkedHashMap<String, Object>();
        document.put("aws_region", awsRegion);
        outputs.forEach((output, value) -> document.put(output.configKey(), value));
        if (testUser != null) {
            var user = new LinkedHashMap<String, Object>();
            user.put("username", testUser.email());
            user.put("password", testUser.password());
            user.put("customer_id", testUser.customerId());
            document.put("test_user", user);
        }
        return document;
    }

    /**
     * @return the required fields that are absent or blank, named as they appear in the
     * written file, empty when the configuration is complete
     */
    public List<String> missingFields() {
        var missing = new ArrayList<String>();
        if (isBlank(awsRegion)) {
            missing.add("aws_region");
        }
        for (StackOutput output : StackOutput.values()) {
            if (output.required() && value(output).isEmpty()) {
                missing.add(output.configKey());
            }
        }
        if (testUser == null) {
            missing.add("test_user");
            return missing;
        }
        if (isBlank(testUser.email())) {
            missing.add("test_user.username");
        }
        if (isBlank(testUser.password())) {
            missing.add("test_user.password");
        }
        if (isBlank(testUser.customerId())) {
            missing.add("test_user.customer_id");
        }
        return missing;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
