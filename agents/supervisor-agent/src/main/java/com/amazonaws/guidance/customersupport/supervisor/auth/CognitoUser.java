package com.amazonaws.guidance.customersupport.supervisor.auth;

/**
 * The customer behind an invocation, as described by their Cognito user pool record.
 *
 * @param username the user pool username (the {@code sub} for this pool, since sign-in
 * is aliased to email)
 * @param customerId the {@code custom:customer_id} attribute, or {@code null} if unset
 * @param givenName the {@code given_name} attribute, or {@code null} if unset
 * @param familyName the {@code family_name} attribute, or {@code null} if unset
 * @param email the {@code email} attribute, or {@code null} if unset
 */
public record CognitoUser(String username, String customerId, String givenName, String familyName, String email) {

    /**
     * Builds a display name from whichever name attributes the user has set.
     * @return the full name, the given name alone, or {@code null} when neither is set
     */
    public String fullName() {
        if (givenName != null && familyName != null) {
            return givenName + " " + familyName;
        }
        return givenName != null ? givenName : familyName;
    }

    /**
     * Renders the user without the attributes that identify them personally, so the
     * result is safe to write to CloudWatch.
     */
    @Override
    public String toString() {
        return "CognitoUser[username=" + username + ", customerId=" + customerId + "]";
    }

}
