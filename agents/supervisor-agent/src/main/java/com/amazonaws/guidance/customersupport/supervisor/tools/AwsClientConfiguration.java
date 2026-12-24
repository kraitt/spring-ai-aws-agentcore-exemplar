package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.sts.StsClient;

/**
 * SigV4-signed AWS clients shared by the sub-agent tools.
 *
 * <p>
 * Unlike the Cognito client these carry the agent's execution role credentials, so that
 * role needs the matching permissions: {@code ssm:GetParameter} on the parameters named by
 * the {@code *_AGENT_RUNTIME_ID_PARAM} environment variables, and
 * {@code sts:GetCallerIdentity}.
 */
@Configuration
public class AwsClientConfiguration {

    /**
     * Parameter Store client used to resolve the sub-agent runtime ids the CDK stack
     * publishes.
     * @param region the region holding the parameters
     */
    @Bean
    SsmClient ssmClient(@Value("${AWS_REGION:eu-west-1}") String region) {
        return SsmClient.builder().region(Region.of(region)).build();
    }

    /**
     * STS client used to resolve the account id that the sub-agent runtime ARNs are built
     * from.
     * @param region the region to call STS in, so the request uses that region's endpoint
     * rather than the global one
     */
    @Bean
    StsClient stsClient(@Value("${AWS_REGION:eu-west-1}") String region) {
        return StsClient.builder().region(Region.of(region)).build();
    }

}
