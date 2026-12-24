package com.amazonaws.guidance.customersupport.frontend.chat;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.testsupport.RecordingRequestFactory;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AgentInvocationTest {

    private static final String ARN = "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-9sCD";

    private final RecordingRequestFactory factory = new RecordingRequestFactory();

    private final AgentInvocation invocation = new AgentInvocation(factory, new ObjectMapper(),
            new DeploymentOutputs("eu-west-1", "client-1", ARN, Optional.empty(), Optional.empty(), Optional.empty()));

    @Test
    void addressesTheRuntimeWithAPercentEncodedArn() throws IOException {
        invocation.open("access-1", "conversation-1", "where is my order").close();

        assertThat(factory.lastRequest().getURI()).hasToString(
                "https://bedrock-agentcore.eu-west-1.amazonaws.com/runtimes/"
                        + "arn%3Aaws%3Abedrock-agentcore%3Aeu-west-1%3A1%3Aruntime%2Fsupervisor-9sCD"
                        + "/invocations?qualifier=DEFAULT");
        assertThat(factory.lastRequest().getMethod()).isEqualTo(HttpMethod.POST);
    }

    @Test
    void carriesTheBearerTokenAndTheSessionId() throws IOException {
        invocation.open("access-1", "conversation-1", "hello").close();

        var headers = factory.lastRequest().getHeaders();
        assertThat(headers.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
        assertThat(headers.getFirst("X-Amzn-Bedrock-AgentCore-Runtime-Session-Id")).isEqualTo("conversation-1");
        assertThat(headers.getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(headers.getAccept()).contains(MediaType.TEXT_EVENT_STREAM);
    }

    @Test
    void sendsThePromptAsJson() throws IOException {
        invocation.open("access-1", "conversation-1", "where is my order?").close();

        assertThat(factory.lastRequest().getBodyAsString()).isEqualTo("{\"prompt\":\"where is my order?\"}");
    }

    @Test
    void escapesAPromptThatWouldOtherwiseBreakTheJson() throws IOException {
        invocation.open("access-1", "conversation-1", "he said \"hello\"\nthen left").close();

        assertThat(factory.lastRequest().getBodyAsString())
                .isEqualTo("{\"prompt\":\"he said \\\"hello\\\"\\nthen left\"}");
    }

}
