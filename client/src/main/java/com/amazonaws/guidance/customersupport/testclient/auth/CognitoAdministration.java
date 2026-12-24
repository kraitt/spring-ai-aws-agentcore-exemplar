package com.amazonaws.guidance.customersupport.testclient.auth;

/**
 * The two things the authentication check does against a user pool with administrator
 * credentials: put a test user in it, and sign that user in.
 *
 * <p>
 * Both go through Cognito's {@code Admin*} operations, which is what separates this from
 * {@link CognitoAuthenticator}: that one signs in the way an application would, through the
 * app client alone, and every other check in this harness uses it. These need
 * {@code cognito-idp:AdminCreateUser} and {@code cognito-idp:AdminInitiateAuth} on the pool,
 * and they need the pool's id, which an application never has.
 *
 * <p>
 * Behind an interface so the check can be exercised without credentials.
 */
public interface CognitoAdministration extends AutoCloseable {

    /**
     * Creates a test user, or leaves an existing one alone.
     *
     * <p>
     * The created user is given no attributes beyond the username, and that matters here: the
     * agents resolve who is calling from the {@code custom:customer_id} attribute on the
     * caller's token, so a user created this way signs in successfully and is then
     * unidentifiable to every agent. {@code --setup-test-users} sets that attribute; this does
     * not.
     *
     * @param userPoolId the pool to create the user in
     * @param username the user's email
     * @param temporaryPassword the password to create them with. Temporary, so the pool puts
     * the user into {@code FORCE_CHANGE_PASSWORD} and their first sign-in has to answer a
     * challenge -- see {@link #signIn}
     * @return whether a user was created or one was already there
     * @throws AuthenticationException when the pool refuses for any reason other than the user
     * already existing
     */
    TestUser createTestUser(String userPoolId, String username, String temporaryPassword);

    /**
     * Signs a test user in as an administrator, answering the first-login challenge if the
     * pool raises one.
     *
     * <p>
     * A user created with a temporary password cannot sign in without setting a permanent one.
     * The challenge is answered with the same password just tried, which promotes it to
     * permanent -- so the first call for a new user changes the pool, and later calls do not.
     *
     * @param userPoolId the pool the user is in
     * @param clientId the app client to authenticate against
     * @param username the user's email
     * @param password the user's password
     * @return their access token, which is what the runtime's JWT authorizer expects
     * @throws AuthenticationException when the pool rejects the login, or answers with neither
     * a token nor a challenge this can answer
     */
    SignIn signIn(String userPoolId, String clientId, String username, String password);

    /**
     * Releases whatever the implementation holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have.
     */
    @Override
    default void close() {
    }

    /** What {@link #createTestUser} found or did. */
    enum TestUser {

        /** The pool had no such user, and now has one. */
        CREATED,

        /** The pool already had one, which counts as success: creating is idempotent. */
        ALREADY_EXISTED
    }

    /**
     * A completed sign-in.
     *
     * @param accessToken the token the caller asked for
     * @param passwordSetPermanently whether answering a first-login challenge was what
     * produced it, which means the user's password has just been made permanent
     */
    record SignIn(String accessToken, boolean passwordSetPermanently) {
    }
}
