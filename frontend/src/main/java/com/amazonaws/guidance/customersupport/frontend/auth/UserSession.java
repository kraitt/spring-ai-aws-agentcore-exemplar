package com.amazonaws.guidance.customersupport.frontend.auth;

import java.util.Optional;

/**
 * Everything the application knows about a signed-in customer, held server side for the life of
 * their HTTP session.
 *
 * @param username the customer's email, the only field that is ever sent to the browser
 * @param tokens the pool's tokens. Never serialised into a response
 * @param conversationId the AgentCore runtime session every turn is invoked under
 * @param customerId the pool's {@code custom:customer_id}, which is the actor AgentCore Memory
 * files this customer's events and records under. Empty when the pool holds none, which leaves
 * the conversation working and the memory panel with nothing to address. Resolved once at
 * sign-in: it is an attribute of the customer, not of the token, so a refresh does not change it
 */
public record UserSession(String username, CognitoTokens tokens, String conversationId,
        Optional<String> customerId) {

    /**
     * @param tokens freshly refreshed tokens
     * @return this session holding them instead
     */
    public UserSession withTokens(CognitoTokens tokens) {
        return new UserSession(username, tokens, conversationId, customerId);
    }

    /**
     * @param conversationId a newly issued runtime session id
     * @return this session holding it instead, which starts a new conversation
     */
    public UserSession withConversationId(String conversationId) {
        return new UserSession(username, tokens, conversationId, customerId);
    }

}
