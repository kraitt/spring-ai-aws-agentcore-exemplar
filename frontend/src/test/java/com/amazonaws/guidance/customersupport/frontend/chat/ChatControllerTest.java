package com.amazonaws.guidance.customersupport.frontend.chat;

import com.amazonaws.guidance.customersupport.frontend.auth.CognitoSignIn;
import com.amazonaws.guidance.customersupport.frontend.auth.CognitoTokens;
import com.amazonaws.guidance.customersupport.frontend.auth.SessionStore;
import com.amazonaws.guidance.customersupport.frontend.auth.UserSession;
import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeCognitoIdentityProviderClient;
import com.amazonaws.guidance.customersupport.frontend.testsupport.RecordingClientHttpResponse;
import com.amazonaws.guidance.customersupport.frontend.testsupport.RecordingRequestFactory;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatControllerTest {

    private static final String ARN = "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-9sCD";

    private static final String ANSWER = "data: {\"event\":{\"messageStop\":{\"stopReason\":\"end_turn\"}}}\n\n";

    private final RecordingRequestFactory factory = new RecordingRequestFactory();

    private final FakeCognitoIdentityProviderClient cognito = new FakeCognitoIdentityProviderClient();

    private static final DeploymentOutputs OUTPUTS =
            new DeploymentOutputs("eu-west-1", "client-1", ARN, Optional.empty(), Optional.empty(), Optional.empty());

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(
            new ChatController(new AgentInvocation(factory, new ObjectMapper(), OUTPUTS),
                    new CognitoSignIn(cognito, OUTPUTS))).build();

    @Test
    void refusesToInvokeBeforeSignIn() throws Exception {
        mockMvc.perform(ask(null, "hello")).andExpect(status().isUnauthorized());

        assertThat(factory.requestCount()).isZero();
    }

    @Test
    void refusesABlankPrompt() throws Exception {
        mockMvc.perform(ask(signedIn(), "   ")).andExpect(status().isBadRequest());

        assertThat(factory.requestCount()).isZero();
    }

    @Test
    void invokesTheRuntimeUnderTheSessionsConversation() throws Exception {
        factory.answeringWith(new RecordingClientHttpResponse(ANSWER.getBytes(UTF_8), HttpStatus.OK));

        mockMvc.perform(ask(signedIn(), "where is my order")).andExpect(request().asyncStarted());

        var sent = factory.lastRequest();
        assertThat(sent.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
        assertThat(sent.getHeaders().getFirst("X-Amzn-Bedrock-AgentCore-Runtime-Session-Id"))
                .isEqualTo("conversation-1");
    }

    @Test
    void refreshesAnAccessTokenThatIsAboutToExpireBeforeInvoking() throws Exception {
        // Refreshing early costs one call. Discovering the expiry part way through an answer
        // cannot be recovered from: the response is already committed.
        var session = new MockHttpSession();
        SessionStore.store(session, new UserSession("ada@example.com",
                new CognitoTokens("access-1", "refresh-1", Instant.now().plusSeconds(5)), "conversation-1",
                Optional.of("CUST001")));
        cognito.issuing("access-2", null, 3600);
        factory.answeringWith(new RecordingClientHttpResponse(ANSWER.getBytes(UTF_8), HttpStatus.OK));

        mockMvc.perform(ask(session, "hello")).andExpect(request().asyncStarted());

        assertThat(factory.lastRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-2");
    }

    @Test
    void refreshesOnceAndRetriesWhenTheRuntimeRejectsTheToken() throws Exception {
        factory.answeringWith(new RecordingClientHttpResponse(new byte[0], HttpStatus.UNAUTHORIZED),
                new RecordingClientHttpResponse(ANSWER.getBytes(UTF_8), HttpStatus.OK));
        cognito.issuing("access-2", null, 3600);

        mockMvc.perform(ask(signedIn(), "hello")).andExpect(request().asyncStarted());

        assertThat(factory.requestCount()).isEqualTo(2);
        assertThat(factory.requests().get(1).getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                .isEqualTo("Bearer access-2");
    }

    @Test
    void givesUpAfterOneRetry() throws Exception {
        // A loop here would turn one bad token into a burst of traffic against the pool.
        factory.answeringWith(new RecordingClientHttpResponse(new byte[0], HttpStatus.UNAUTHORIZED),
                new RecordingClientHttpResponse(new byte[0], HttpStatus.UNAUTHORIZED));
        cognito.issuing("access-2", null, 3600);

        mockMvc.perform(ask(signedIn(), "hello")).andExpect(status().isUnauthorized());

        assertThat(factory.requestCount()).isEqualTo(2);
    }

    @Test
    void answersUnauthorizedWhenTheRefreshTokenIsNoLongerHonoured() throws Exception {
        factory.answeringWith(new RecordingClientHttpResponse(new byte[0], HttpStatus.UNAUTHORIZED));
        cognito.failingWith(NotAuthorizedException.builder().message("Refresh Token has expired").build());

        mockMvc.perform(ask(signedIn(), "hello")).andExpect(status().isUnauthorized());
    }

    @Test
    void carriesThroughAFailureTheRuntimeExplained() throws Exception {
        factory.answeringWith(
                new RecordingClientHttpResponse("runtime is not ready".getBytes(UTF_8), HttpStatus.SERVICE_UNAVAILABLE));

        mockMvc.perform(ask(signedIn(), "hello")).andExpect(status().isServiceUnavailable());

        assertThat(factory.requestCount()).isEqualTo(1);
    }

    @Test
    void issuesAFreshConversationIdOnRequest() throws Exception {
        var session = signedIn();
        var before = SessionStore.find(session).orElseThrow().conversationId();

        mockMvc.perform(post("/api/conversation").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").isNotEmpty());

        assertThat(SessionStore.find(session).orElseThrow().conversationId()).isNotEqualTo(before);
    }

    @Test
    void refusesToStartAConversationBeforeSignIn() throws Exception {
        mockMvc.perform(post("/api/conversation")).andExpect(status().isUnauthorized());
    }

    private static MockHttpServletRequestBuilder ask(MockHttpSession session, String prompt) {
        var request = post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"%s\"}".formatted(prompt));
        return session == null ? request : request.session(session);
    }

    private static MockHttpSession signedIn() {
        var session = new MockHttpSession();
        SessionStore.store(session, new UserSession("ada@example.com",
                new CognitoTokens("access-1", "refresh-1", Instant.now().plusSeconds(3600)), "conversation-1",
                Optional.of("CUST001")));
        return session;
    }

}
