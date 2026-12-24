package com.amazonaws.guidance.customersupport.frontend.auth;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeCognitoIdentityProviderClient;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthControllerTest {

    private static final DeploymentOutputs OUTPUTS = new DeploymentOutputs("eu-west-1", "client-1",
            "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-1", Optional.empty(),
            Optional.of("example.supervisor-model"), Optional.of("example.agent-model"));

    private final FakeCognitoIdentityProviderClient cognito = new FakeCognitoIdentityProviderClient();

    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new AuthController(new CognitoSignIn(cognito, OUTPUTS), new CustomerDirectory(cognito),
                    OUTPUTS))
            .build();

    @Test
    void signsInAndNamesTheCustomer() throws Exception {
        cognito.issuing("access-1", "refresh-1", 3600);
        var session = new MockHttpSession();

        mockMvc.perform(post("/api/login").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada@example.com\",\"password\":\"secret\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("ada@example.com"))
                .andExpect(jsonPath("$.conversationId").isNotEmpty())
                .andExpect(jsonPath("$.supervisorModelId").value("example.supervisor-model"))
                .andExpect(jsonPath("$.agentModelId").value("example.agent-model"));
    }

    /**
     * Resolved once, here, rather than on every memory lookup. It is the actor half of the
     * conversation id the supervisor files memory under, so without it the memory panel has no
     * namespace to read.
     */
    @Test
    void remembersTheCustomerIdMemoryIsFiledUnder() throws Exception {
        cognito.issuing("access-1", "refresh-1", 3600);
        cognito.describing("8c7e-uuid-username", "custom:customer_id", "CUST001");

        assertThat(signIn().customerId()).contains("CUST001");
    }

    /**
     * A pool that holds no customer id must still sign the customer in. The conversation does
     * not depend on it -- only the memory panel does, and it reports its own absence.
     */
    @Test
    void signsInACustomerThePoolHoldsNoCustomerIdFor() throws Exception {
        cognito.issuing("access-1", "refresh-1", 3600);
        cognito.describing("8c7e-uuid-username", "given_name", "Ada");

        assertThat(signIn().customerId()).isEmpty();
    }

    @Test
    void neverRevealsATokenToTheBrowser() throws Exception {
        // The whole reason the tokens live in the session rather than in the response.
        cognito.issuing("access-1", "refresh-1", 3600);

        mockMvc.perform(post("/api/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada@example.com\",\"password\":\"secret\"}"))
                .andExpect(content().string(not(containsString("access-1"))))
                .andExpect(content().string(not(containsString("refresh-1"))));
    }

    @Test
    void answersUnauthorizedWhenThePoolRejectsTheCredentials() throws Exception {
        cognito.failingWith(NotAuthorizedException.builder().message("Incorrect username or password.").build());

        mockMvc.perform(post("/api/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada@example.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refusesCredentialsThatAreNotThere() throws Exception {
        mockMvc.perform(post("/api/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"  \",\"password\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void answersUnauthorizedForSessionLookupsBeforeSignIn() throws Exception {
        mockMvc.perform(get("/api/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void reportsTheSignedInCustomer() throws Exception {
        var session = signedIn();

        mockMvc.perform(get("/api/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("ada@example.com"))
                .andExpect(jsonPath("$.conversationId").value("conversation-1"))
                .andExpect(jsonPath("$.supervisorModelId").value("example.supervisor-model"))
                .andExpect(jsonPath("$.agentModelId").value("example.agent-model"));
    }

    @Test
    void logoutClearsTheSession() throws Exception {
        var session = signedIn();

        mockMvc.perform(post("/api/logout").session(session)).andExpect(status().isNoContent());

        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void logoutIsHarmlessWhenNobodyIsSignedIn() throws Exception {
        mockMvc.perform(post("/api/logout")).andExpect(status().isNoContent());
    }

    /**
     * @return the session sign-in created
     * <p>
     * Read off the result rather than passed in: login invalidates the session the browser
     * arrived with and issues a fresh one, so the session under test is the one the response
     * carries and never the one handed to the request.
     */
    private UserSession signIn() throws Exception {
        var result = mockMvc.perform(post("/api/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada@example.com\",\"password\":\"secret\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return SessionStore.find(result.getRequest().getSession(false)).orElseThrow();
    }

    private static MockHttpSession signedIn() {
        var session = new MockHttpSession();
        SessionStore.store(session, new UserSession("ada@example.com",
                new CognitoTokens("access-1", "refresh-1", Instant.now().plusSeconds(3600)), "conversation-1",
                Optional.of("CUST001")));
        return session;
    }

}
