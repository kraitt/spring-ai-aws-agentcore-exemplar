package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.regions.Region;

import static org.assertj.core.api.Assertions.assertThat;

class AwsClientConfigurationTest {

    private final AwsClientConfiguration configuration = new AwsClientConfiguration();

    @Test
    void buildsTheParameterStoreClientInTheConfiguredRegion() {
        try (var client = configuration.ssmClient(Region.EU_WEST_1.toString())) {
            assertThat(client.serviceClientConfiguration().region()).isEqualTo(Region.EU_WEST_1);
        }
    }

    /**
     * STS is given an explicit region so the call goes to that region's endpoint rather than
     * the global one.
     */
    @Test
    void buildsTheStsClientInTheConfiguredRegion() {
        try (var client = configuration.stsClient("eu-west-1")) {
            assertThat(client.serviceClientConfiguration().region()).isEqualTo(Region.EU_WEST_1);
        }
    }

}
