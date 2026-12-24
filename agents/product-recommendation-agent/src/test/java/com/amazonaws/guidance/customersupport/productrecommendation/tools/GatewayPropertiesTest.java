package com.amazonaws.guidance.customersupport.productrecommendation.tools;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class GatewayPropertiesTest {

    @Test
    void buildsBothGatewayHostsFromTheIdsAndRegion() {
        var properties = new GatewayProperties("sponsored123", "organic456", "eu-west-1", null, null);

        // Sponsored first: that is the order the model sees the two gateways' tools in.
        assertThat(properties.gateways())
                .extracting(GatewayProperties.Gateway::name, GatewayProperties.Gateway::baseUri)
                .containsExactly(
                        tuple("sponsored", "https://sponsored123.gateway.bedrock-agentcore.eu-west-1.amazonaws.com"),
                        tuple("organic", "https://organic456.gateway.bedrock-agentcore.eu-west-1.amazonaws.com"));
    }

    @Test
    void needsBothGatewayIdsToBeConfigured() {
        assertThat(new GatewayProperties("sponsored123", "organic456", "eu-west-1", null, null).isConfigured())
                .isTrue();
        assertThat(new GatewayProperties("sponsored123", null, "eu-west-1", null, null).isConfigured()).isFalse();
        assertThat(new GatewayProperties(null, "organic456", "eu-west-1", null, null).isConfigured()).isFalse();
        assertThat(new GatewayProperties("   ", "   ", "eu-west-1", null, null).isConfigured()).isFalse();
    }

    @Test
    void namesOnlyTheGatewayIdsThatAreMissing() {
        assertThat(new GatewayProperties("sponsored123", null, "eu-west-1", null, null).missingDescription())
                .isEqualTo("ORGANIC_GATEWAY_ID environment variable not set");
        assertThat(new GatewayProperties(null, "organic456", "eu-west-1", null, null).missingDescription())
                .isEqualTo("SPONSORED_GATEWAY_ID environment variable not set");
        assertThat(new GatewayProperties(null, null, "eu-west-1", null, null).missingDescription())
                .isEqualTo("SPONSORED_GATEWAY_ID and ORGANIC_GATEWAY_ID environment variables not set");
    }

    @Test
    void fallsBackToDefaultTimeouts() {
        var properties = new GatewayProperties("sponsored123", "organic456", "eu-west-1", null, null);

        assertThat(properties.requestTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void keepsSuppliedTimeouts() {
        var properties = new GatewayProperties("sponsored123", "organic456", "eu-west-1", Duration.ofSeconds(5),
                Duration.ofSeconds(2));

        assertThat(properties.requestTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
    }
}
