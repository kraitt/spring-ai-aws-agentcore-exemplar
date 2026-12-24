package com.amazonaws.guidance.customersupport.testclient.users;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.auth.CognitoAdministration;

/**
 * What {@code --setup-test-users} does to a user pool: put a customer in it with the
 * attributes the agents read, and leave them with a password they can sign in with.
 *
 * <p>
 * This overlaps {@link CognitoAdministration} and is separate from it on purpose. That one
 * backs {@code --verify-authentication}, which creates a user with no attributes and a
 * <em>temporary</em> password whose first sign-in has to answer a challenge. This one creates
 * the customer the agents can actually serve -- {@code custom:customer_id} and all -- and makes
 * the password permanent immediately, so every later sign-in is an ordinary one. Merging them
 * would mean one of the two modes silently changing behaviour.
 *
 * <p>
 * Behind an interface so the mode can be exercised without credentials.
 */
public interface CustomerAdministration extends AutoCloseable {

    /**
     * Creates a customer, or resets an existing one's password.
     *
     * <p>
     * Idempotent: running this again against a pool that already holds the roster is how a
     * forgotten password is recovered, and it is the only way, since a password cannot be read
     * back out of Cognito.
     *
     * @param userPoolId the pool to work in
     * @param customer the customer to create, whose email is the username
     * @param password the password to leave them with, permanent either way
     * @return whether the customer was created or already there
     * @throws AuthenticationException when the pool refuses, which is reported against that one
     * customer rather than ending the run
     */
    Outcome upsert(String userPoolId, TestCustomer customer, String password);

    /**
     * Releases whatever the implementation holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have.
     */
    @Override
    default void close() {
    }

    /** What {@link #upsert} found or did. */
    enum Outcome {

        /** The pool had no such customer, and now has one. */
        CREATED,

        /** The pool already had one, whose password has been reset to the one given. */
        PASSWORD_UPDATED
    }
}
