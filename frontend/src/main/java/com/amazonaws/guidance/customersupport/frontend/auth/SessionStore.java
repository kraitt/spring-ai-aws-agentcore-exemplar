package com.amazonaws.guidance.customersupport.frontend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;

/**
 * Reads and writes the one attribute the HTTP session carries.
 *
 * <p>
 * A plain attribute rather than a session-scoped bean: it keeps the controllers testable
 * without a request context, and makes the single place tokens are stored obvious from the
 * call sites.
 *
 * <p>
 * The session itself is addressed by an {@code HttpOnly}, {@code SameSite=Strict} cookie, so
 * the tokens below are unreachable from page JavaScript. That is the point of holding them
 * here rather than sending them to the browser.
 */
public final class SessionStore {

    private static final String ATTRIBUTE = "frontend.user-session";

    private SessionStore() {
    }

    /**
     * @param session the session to read, possibly null when none has been created
     * @return the signed-in customer, empty when there is none
     */
    public static Optional<UserSession> find(HttpSession session) {
        if (session == null) {
            return Optional.empty();
        }
        return Optional.ofNullable((UserSession) session.getAttribute(ATTRIBUTE));
    }

    /**
     * @param request the request to read the session of
     * @return the signed-in customer, empty when there is none
     * <p>
     * Takes the request rather than the session so that no session is created as a side effect
     * of asking. {@code getSession(false)} returns null instead, which is the honest answer for
     * a caller who has not signed in.
     */
    public static Optional<UserSession> find(HttpServletRequest request) {
        return find(request.getSession(false));
    }

    /**
     * @param session the session to write to
     * @param value the customer to remember
     */
    public static void store(HttpSession session, UserSession value) {
        session.setAttribute(ATTRIBUTE, value);
    }

}
