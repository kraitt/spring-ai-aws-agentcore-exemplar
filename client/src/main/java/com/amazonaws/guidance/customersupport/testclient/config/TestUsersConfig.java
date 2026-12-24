package com.amazonaws.guidance.customersupport.testclient.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * The contents of {@code scripts/test-users-config-<region>.json}, as written by
 * {@code --setup-test-users}.
 *
 * <p>
 * The field names are mapped explicitly rather than through a mapper-wide naming strategy,
 * so the mapping survives being handed a differently configured {@link
 * com.fasterxml.jackson.databind.ObjectMapper}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TestUsersConfig(String region, String profile, @JsonProperty("user_pool_id") String userPoolId,
        @JsonProperty("client_id") String clientId, @JsonProperty("runtime_arn") String runtimeArn,
        List<TestUser> users) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TestUser(String email, @JsonProperty("customer_id") String customerId, String password) {
    }
}
