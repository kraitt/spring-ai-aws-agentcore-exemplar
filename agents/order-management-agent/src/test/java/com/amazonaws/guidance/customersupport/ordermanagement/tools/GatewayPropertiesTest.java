package com.amazonaws.guidance.customersupport.ordermanagement.tools;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayPropertiesTest {

    @Test
    void buildsTheGatewayHostFromTheIdAndRegion() {
        var properties = new GatewayProperties("abc123", "eu-west-1", null, null);

        assertThat(properties.baseUri())
                .isEqualTo("https://abc123.gateway.bedrock-agentcore.eu-west-1.amazonaws.com");
    }

    @Test
    void isNotConfiguredWithoutAGatewayId() {
        assertThat(new GatewayProperties(null, "eu-west-1", null, null).isConfigured()).isFalse();
        assertThat(new GatewayProperties("   ", "eu-west-1", null, null).isConfigured()).isFalse();
        assertThat(new GatewayProperties("abc123", "eu-west-1", null, null).isConfigured()).isTrue();
    }

    @Test
    void fallsBackToDefaultTimeouts() {
        var properties = new GatewayProperties("abc123", "eu-west-1", null, null);

        assertThat(properties.requestTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void keepsSuppliedTimeouts() {
        var properties = new GatewayProperties("abc123", "eu-west-1",
                Duration.ofSeconds(5), Duration.ofSeconds(2));

        assertThat(properties.requestTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
    }
}
