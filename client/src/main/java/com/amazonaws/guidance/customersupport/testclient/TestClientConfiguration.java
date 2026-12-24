package com.amazonaws.guidance.customersupport.testclient;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class TestClientConfiguration {

    /**
     * The JSON mapper the config loader and the response parser share.
     * <p>
     * Declared rather than autoconfigured: Spring Boot 4.1 autoconfigures a <em>Jackson 3</em>
     * mapper ({@code tools.jackson.databind.ObjectMapper}), and this module is written
     * against Jackson 2, which is on the classpath because the AWS SDK depends on it. The two
     * are unrelated types, so the autoconfigured bean cannot satisfy these injection points.
     * <p>
     * Nothing here participates in Spring's HTTP message conversion -- the parser reads the
     * response body itself -- so a plain mapper is all this needs.
     */
    @Bean
    ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    /**
     * The supervisor fans out to sub-agents, each with a model round trip, so it is slow by
     * HTTP standards and the timeout is set well above a normal HTTP call to allow for it.
     */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    RestClient agentCoreRestClient(RestClient.Builder builder) {
        return builder
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(HttpClientSettings.defaults().withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)))
                .build();
    }
}
