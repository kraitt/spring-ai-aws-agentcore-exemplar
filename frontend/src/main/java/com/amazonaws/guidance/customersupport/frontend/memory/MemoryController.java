package com.amazonaws.guidance.customersupport.frontend.memory;

import com.amazonaws.guidance.customersupport.frontend.auth.SessionStore;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reports what AgentCore Memory holds for the signed-in customer.
 *
 * <p>
 * The actor is taken from the session and from nowhere else. It is the customer id the
 * supervisor files memory under, and accepting one from the browser instead would let any
 * signed-in customer read any other customer's memory by asking for their id.
 *
 * <p>
 * Three answers, deliberately distinguishable. A 200 means the memory was read, and holding
 * nothing is one of the things it can have been read to be. A 503 carrying a reason means it
 * could not be read at all. Collapsing those two would let a missing permission present itself
 * as a customer the assistant has learned nothing about, which is the one failure this panel
 * must not have -- it would be a broken demonstration shown as a working one.
 */
@RestController
@RequestMapping("/api")
public class MemoryController {

    private static final Logger log = LoggerFactory.getLogger(MemoryController.class);

    private final AgentCoreMemory memory;

    public MemoryController(AgentCoreMemory memory) {
        this.memory = memory;
    }

    /**
     * @param request the request whose session names the customer and the conversation
     * @return both halves of what memory holds, 401 when nobody is signed in, or 503 with the
     * reason when memory cannot be read
     */
    @GetMapping("/memory")
    public ResponseEntity<?> memory(HttpServletRequest request) {
        var found = SessionStore.find(request);
        if (found.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        var session = found.get();
        var actorId = session.customerId();
        if (actorId.isEmpty()) {
            // Nothing to read under. The conversation still works, so this is reported as the
            // panel being unavailable rather than as the request failing.
            return unavailable("The user pool holds no custom:customer_id for %s, so there is no actor to read "
                    .formatted(session.username()) + "AgentCore Memory under.");
        }

        try {
            return ResponseEntity.ok(memory.read(actorId.get(), session.conversationId()));
        }
        catch (MemoryUnavailableException ex) {
            log.info("Could not read memory for {}: {}", session.username(), ex.getMessage());
            return unavailable(ex.getMessage());
        }
    }

    private static ResponseEntity<Unavailable> unavailable(String reason) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Unavailable(reason));
    }

    /**
     * Why memory could not be read.
     *
     * @param reason carried through to the browser and shown in the panel. The commonest causes
     * are a deployment without memory and credentials without
     * {@code bedrock-agentcore:ListEvents}, and naming which one saves whoever is running the
     * demonstration from reading it as an empty memory
     */
    public record Unavailable(String reason) {
    }

}
