package com.amazonaws.guidance.customersupport.frontend.chat;

import com.amazonaws.guidance.customersupport.frontend.auth.AuthenticationFailedException;
import com.amazonaws.guidance.customersupport.frontend.auth.CognitoSignIn;
import com.amazonaws.guidance.customersupport.frontend.auth.SessionStore;
import com.amazonaws.guidance.customersupport.frontend.auth.UserSession;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Carries a turn of the conversation to the supervisor and streams its answer back.
 *
 * <p>
 * Every failure that can be reported as a status is settled here, before the first byte goes
 * out. Once the stream has opened the status is committed and the only thing left to report
 * with is an error frame -- which is why the token is refreshed and the invocation retried
 * up here rather than inside {@link AgentStream}.
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    /**
     * How much notice is taken of an access token that is about to expire. Refreshing early
     * costs one call; discovering the expiry part way through an answer cannot be recovered
     * from at all.
     */
    private static final Duration REFRESH_MARGIN = Duration.ofSeconds(60);

    private final AgentInvocation invocation;

    private final CognitoSignIn signIn;

    public ChatController(AgentInvocation invocation, CognitoSignIn signIn) {
        this.invocation = invocation;
        this.signIn = signIn;
    }

    /**
     * @param turn what the customer asked
     * @param request the request whose session names the customer and the conversation
     * @return the runtime's answer as a server-sent event stream, or a status describing why
     * there is none
     */
    @PostMapping(value = "/chat", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> chat(@RequestBody ChatRequest turn, HttpServletRequest request) {
        var httpSession = request.getSession(false);
        var found = SessionStore.find(httpSession);
        if (found.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (turn.prompt() == null || turn.prompt().isBlank()) {
            return ResponseEntity.badRequest().build();
        }

        var session = found.get();
        if (session.tokens().expiresWithin(REFRESH_MARGIN)) {
            try {
                session = session.withTokens(signIn.refresh(session.tokens()));
                SessionStore.store(httpSession, session);
            }
            catch (AuthenticationFailedException ex) {
                log.info("Refresh before invoking failed for {}: {}", session.username(), ex.getMessage());
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            }
        }

        ClientHttpResponse response;
        try {
            response = invocation.open(session.tokens().accessToken(), session.conversationId(), turn.prompt());

            if (rejectedTheToken(response)) {
                // The token looked current but the runtime would not take it. One refresh, one
                // retry, then the customer signs in again -- a loop here would turn a bad token
                // into a burst of traffic against the pool.
                response.close();
                try {
                    session = session.withTokens(signIn.refresh(session.tokens()));
                }
                catch (AuthenticationFailedException ex) {
                    log.info("Refresh after rejection failed for {}: {}", session.username(), ex.getMessage());
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
                }
                SessionStore.store(httpSession, session);
                response = invocation.open(session.tokens().accessToken(), session.conversationId(), turn.prompt());

                if (rejectedTheToken(response)) {
                    response.close();
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
                }
            }

            if (response.getStatusCode().isError()) {
                return failure(response);
            }
        }
        catch (IOException ex) {
            log.warn("Could not reach the supervisor runtime: {}", ex.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }

        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                // Proxies that buffer would undo the flushing in AgentStream, and a browser
                // that cached the stream would replay a stale answer.
                .header("Cache-Control", "no-cache")
                .header("X-Accel-Buffering", "no")
                .body(new AgentStream(response));
    }

    /**
     * Starts a new conversation by issuing a fresh runtime session id.
     * @param request the request whose session is being reset
     * @return the new conversation id, or 401 when nobody is signed in
     * <p>
     * The turns already spoken are not deleted -- they stay in AgentCore Memory under the old
     * id. This only stops the next turn from being related to them.
     */
    @PostMapping("/conversation")
    public ResponseEntity<ConversationResponse> newConversation(HttpServletRequest request) {
        var httpSession = request.getSession(false);
        return SessionStore.find(httpSession).map(session -> {
            var started = session.withConversationId(ConversationId.generate());
            SessionStore.store(httpSession, started);
            return ResponseEntity.ok(new ConversationResponse(started.conversationId()));
        }).orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    /**
     * @param response the runtime's response
     * @return whether it declined the token specifically, as opposed to failing for some other
     * reason. Only these two statuses are worth a refresh; retrying a 500 with a new token
     * would just fail again
     */
    private static boolean rejectedTheToken(ClientHttpResponse response) throws IOException {
        var status = response.getStatusCode();
        return status.value() == HttpStatus.UNAUTHORIZED.value() || status.value() == HttpStatus.FORBIDDEN.value();
    }

    /**
     * @param response the failed response, which is read and closed here
     * @return the runtime's own status and message, so a failure the runtime explained is not
     * flattened into a generic one
     */
    private static ResponseEntity<StreamingResponseBody> failure(ClientHttpResponse response) throws IOException {
        String body;
        try (response; var stream = response.getBody()) {
            body = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        var status = response.getStatusCode();
        log.warn("The supervisor runtime answered {}: {}", status.value(), body);
        return ResponseEntity.status(status)
                .contentType(MediaType.TEXT_PLAIN)
                .body(output -> output.write(body.getBytes(StandardCharsets.UTF_8)));
    }

    /** @param prompt what the customer asked */
    public record ChatRequest(String prompt) {
    }

    /** @param conversationId the runtime session subsequent turns will be invoked under */
    public record ConversationResponse(String conversationId) {
    }

}
