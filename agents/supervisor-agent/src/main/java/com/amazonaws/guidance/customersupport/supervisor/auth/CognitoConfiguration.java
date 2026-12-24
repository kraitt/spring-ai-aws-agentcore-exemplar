package com.amazonaws.guidance.customersupport.supervisor.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;

@Configuration
public class CognitoConfiguration {

    /**
     * A user pool client used only for {@code GetUser}.
     *
     * <p>
     * {@code GetUser} authorizes on the access token in the request body rather than on
     * SigV4, so the client carries no AWS credentials: the agent's execution role needs
     * no {@code cognito-idp} permission for this call, and the lookup works the same when
     * running locally against the deployed user pool.
     * @param region the region hosting the user pool
     */
    @Bean
    CognitoIdentityProviderClient cognitoIdentityProviderClient(@Value("${aws.cognito.region}") String region) {
        return CognitoIdentityProviderClient.builder()
                .region(Region.of(region))
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .build();
    }

}
