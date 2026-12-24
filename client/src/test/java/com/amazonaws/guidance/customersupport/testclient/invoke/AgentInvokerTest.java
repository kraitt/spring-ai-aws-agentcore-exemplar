package com.amazonaws.guidance.customersupport.testclient.invoke;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AgentInvokerTest {

    private static final String ARN = "arn:aws:bedrock-agentcore:eu-west-1:111122223333:runtime/supervisor-xyz";

    private MockRestServiceServer server;

    private AgentInvoker invoker;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        this.server = MockRestServiceServer.bindTo(builder).build();
        this.invoker = new AgentInvoker(builder.build(), new InvocationEventParser(new ObjectMapper()), "eu-west-1");
    }

    @Test
    void postsThePromptToTheRuntimeWithTheCallersToken() {
        server.expect(requestTo("https://bedrock-agentcore.eu-west-1.amazonaws.com/runtimes/"
                + "arn%3Aaws%3Abedrock-agentcore%3Aeu-west-1%3A111122223333%3Aruntime%2Fsupervisor-xyz"
                + "/invocations?qualifier=DEFAULT"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer token-abc"))
                .andExpect(header("X-Amzn-Bedrock-AgentCore-Runtime-Session-Id", "test-order-1"))
                .andExpect(content().json("{\"prompt\": \"What is the status of my recent orders?\"}"))
                .andRespond(withSuccess("{\"response\": \"3 orders\"}", MediaType.APPLICATION_JSON));

        var result = invoker.invoke(ARN, "token-abc", "test-order-1", "What is the status of my recent orders?",
                new InvocationEventListener() {
                });

        assertThat(result.text()).isEqualTo("3 orders");
        server.verify();
    }

    @Test
    void reportsANonSuccessStatusWithItsBody() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/invocations")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).body("AccessDeniedException"));

        assertThatThrownBy(() -> invoker.invoke(ARN, "token-abc", "test-order-1", "hi",
                new InvocationEventListener() {
                })).isInstanceOf(InvocationException.class)
                .hasMessageContaining("403")
                .hasMessageContaining("AccessDeniedException");
    }
}
