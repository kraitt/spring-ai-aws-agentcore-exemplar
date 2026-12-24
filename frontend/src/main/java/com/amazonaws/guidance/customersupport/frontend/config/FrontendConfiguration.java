package com.amazonaws.guidance.customersupport.frontend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Wires the three things the application needs before it can serve a request: what was
 * deployed, how to reach the user pool, and how to reach the runtime.
 *
 * <p>
 * The {@link ObjectMapper} injected here is Jackson 3's
 * ({@code tools.jackson.databind}), which is what Spring Boot 4.1 autoconfigures. Jackson 2 is
 * on the classpath because the AWS SDK depends on it, but has no bean -- asking for
 * {@code com.fasterxml.jackson.databind.ObjectMapper} would fail to start.
 */
@Configuration
public class FrontendConfiguration {

    /**
     * The supervisor fans out to sub-agents, each with a model round trip, so it is slow by
     * HTTP standards. The read timeout is set well above a normal call to allow for that; it
     * bounds the gap between chunks rather than the length of the whole answer.
     */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(180);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    DeploymentOutputs deploymentOutputs(FrontendProperties properties, ObjectMapper objectMapper) {
        return new DeploymentOutputsLoader(objectMapper).load(Path.of(properties.deploymentOutputs()));
    }

    /**
     * @return a user pool client carrying no identity of its own
     * <p>
     * {@code InitiateAuth} is an unauthenticated API -- the credentials being presented are the
     * customer's own username and password. Anonymous credentials say so explicitly, and stop
     * the SDK from resolving whatever profile happens to be on the machine, which would give
     * the application an AWS identity it has no use for.
     */
    @Bean
    CognitoIdentityProviderClient cognitoIdentityProviderClient(DeploymentOutputs outputs) {
        return CognitoIdentityProviderClient.builder()
                .region(Region.of(outputs.region()))
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .build();
    }

    /**
     * @return the data plane client the memory panel reads events and records through
     * <p>
     * The default credential chain, unlike the user pool client above. These calls are signed
     * with an AWS identity rather than with the customer's token, so the application does hold
     * one -- the developer's, when it runs locally against a deployed stack. The identity needs
     * {@code bedrock-agentcore:ListEvents} and {@code ListMemoryRecords}, and nothing else in
     * this application has ever needed an AWS permission.
     * <p>
     * What the identity must never do is decide whose memory is read. That is the actor the
     * session names; see {@code MemoryController}.
     */
    @Bean
    BedrockAgentCoreClient bedrockAgentCoreClient(DeploymentOutputs outputs) {
        return BedrockAgentCoreClient.builder().region(Region.of(outputs.region())).build();
    }

    /**
     * @return the control plane client the memory resource's strategies are discovered through
     * <p>
     * Asked once, for the namespace templates the CDK stack named. Needs
     * {@code bedrock-agentcore:GetMemory}.
     */
    @Bean
    BedrockAgentCoreControlClient bedrockAgentCoreControlClient(DeploymentOutputs outputs) {
        return BedrockAgentCoreControlClient.builder().region(Region.of(outputs.region())).build();
    }

    /**
     * @return the factory the runtime is invoked through
     * <p>
     * A factory rather than a {@code RestClient}: the invocation has to hand its response back
     * still open, so that the status can be inspected before the servlet response is committed.
     * {@code RestClient.exchange} closes the response when its callback returns, which would
     * make that impossible.
     * <p>
     * The JDK client specifically, rather than {@code ClientHttpRequestFactoryBuilder.detect()}:
     * it reads the response with {@code BodyHandlers.ofInputStream}, so the body arrives as it
     * is produced. A factory that buffered the body would defeat the streaming this whole
     * application exists to provide, and would do so silently -- the answer would still be
     * correct, just delivered all at once at the end.
     */
    @Bean
    ClientHttpRequestFactory agentRequestFactory() {
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

}
