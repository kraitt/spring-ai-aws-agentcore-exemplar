package com.amazonaws.guidance.customersupport.supervisor.auth;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;

import static org.assertj.core.api.Assertions.assertThat;

class CognitoConfigurationTest {

    private final CognitoConfiguration configuration = new CognitoConfiguration();

    @Test
    void buildsTheUserPoolClientInTheConfiguredRegion() {
        try (var client = configuration.cognitoIdentityProviderClient("eu-west-1")) {
            assertThat(client.serviceClientConfiguration().region()).isEqualTo(Region.EU_WEST_1);
        }
    }

    /**
     * {@code GetUser} authorizes on the access token in the request body rather than on
     * SigV4, so the client deliberately carries no AWS credentials — that is what keeps the
     * agent's execution role free of any {@code cognito-idp} permission.
     */
    @Test
    void buildsTheUserPoolClientWithoutAwsCredentials() {
        try (var client = configuration.cognitoIdentityProviderClient("eu-west-1")) {
            assertThat(client.serviceClientConfiguration().credentialsProvider())
                    .isInstanceOf(AnonymousCredentialsProvider.class);
        }
    }

}
