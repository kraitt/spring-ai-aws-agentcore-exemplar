package com.amazonaws.guidance.customersupport.frontend.auth;

import com.amazonaws.guidance.customersupport.frontend.chat.ConversationId;
import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signs a customer in, reports who is signed in, and signs them out.
 *
 * <p>
 * No response from this controller carries a token. The browser learns only a username, the
 * current conversation id and which models are answering, which is all it needs to render; the credentials that reach the
 * runtime stay in the session.
 */
@RestController
@RequestMapping("/api")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final CognitoSignIn signIn;

    private final CustomerDirectory customers;

    private final DeploymentOutputs outputs;

    public AuthController(CognitoSignIn signIn, CustomerDirectory customers, DeploymentOutputs outputs) {
        this.signIn = signIn;
        this.customers = customers;
        this.outputs = outputs;
    }

    /**
     * @param credentials what the customer typed
     * @param request the request whose session the tokens are stored against
     * @return the signed-in customer, or 401 when the pool will not have them
     */
    @PostMapping("/login")
    public ResponseEntity<SessionResponse> login(@RequestBody LoginRequest credentials, HttpServletRequest request) {
        if (credentials.username() == null || credentials.username().isBlank() || credentials.password() == null
                || credentials.password().isEmpty()) {
            return ResponseEntity.badRequest().build();
        }

        CognitoTokens tokens;
        try {
            tokens = signIn.signIn(credentials.username(), credentials.password());
        }
        catch (AuthenticationFailedException ex) {
            // Logged without the exception's stack trace and, more to the point, without the
            // request body: a rejected password is still a password.
            log.info("Sign-in rejected for {}: {}", credentials.username(), ex.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        // A fresh session for a fresh sign-in: reusing the one the browser arrived with would
        // let a session id captured before authentication remain valid after it.
        var existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        // One extra round trip, taken here rather than per memory lookup: the customer id is an
        // attribute of the customer rather than of the token, so it does not change under them.
        var session = new UserSession(credentials.username(), tokens, ConversationId.generate(),
                customers.customerId(tokens.accessToken()));
        SessionStore.store(request.getSession(true), session);
        return ResponseEntity.ok(SessionResponse.of(session, outputs));
    }

    /**
     * @param request the request to read the session of
     * @return who is signed in, or 401 when nobody is
     * <p>
     * Called once on load so the application can go straight to the conversation after a
     * refresh, rather than showing the login screen to someone who is already signed in.
     */
    @GetMapping("/session")
    public ResponseEntity<SessionResponse> session(HttpServletRequest request) {
        return SessionStore.find(request)
                .map(session -> ResponseEntity.ok(SessionResponse.of(session, outputs)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    /**
     * @param request the request whose session is being ended
     * @return 204, whether or not there was a session to end
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * @param username the customer's email
     * @param password the customer's password, which travels no further than
     * {@link CognitoSignIn}
     */
    public record LoginRequest(String username, String password) {
    }

    /**
     * What the browser is told about its session. Deliberately holds no token.
     *
     * @param username who is signed in
     * @param conversationId the runtime session the conversation is running under, shown in the
     * status bar so a support engineer can correlate it with the runtime's logs
     * @param supervisorModelId the Bedrock model the supervisor invokes, null when the
     * deployment did not record it
     * @param agentModelId the Bedrock model the specialist agents invoke, null likewise
     */
    public record SessionResponse(String username, String conversationId, String supervisorModelId,
            String agentModelId) {

        static SessionResponse of(UserSession session, DeploymentOutputs outputs) {
            return new SessionResponse(session.username(), session.conversationId(),
                    outputs.supervisorModelId().orElse(null), outputs.agentModelId().orElse(null));
        }

    }

}
