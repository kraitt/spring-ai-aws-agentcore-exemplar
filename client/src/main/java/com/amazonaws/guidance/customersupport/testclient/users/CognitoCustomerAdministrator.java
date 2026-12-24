package com.amazonaws.guidance.customersupport.testclient.users;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@link CustomerAdministration} against a deployed user pool, through the {@code cognito-idp}
 * SDK client.
 */
public class CognitoCustomerAdministrator implements CustomerAdministration {

    /**
     * The attribute every agent resolves the caller from. Custom attributes are namespaced by
     * Cognito, so the name written here is the name read off the token.
     */
    private static final String CUSTOMER_ID_ATTRIBUTE = "custom:customer_id";

    private final CognitoIdentityProviderClient client;

    public CognitoCustomerAdministrator(CognitoIdentityProviderClient client) {
        this.client = client;
    }

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return an administrator the caller must close
     */
    public static CognitoCustomerAdministrator forRegion(String region, String profile) {
        var builder = CognitoIdentityProviderClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CognitoCustomerAdministrator(builder.build());
    }

    @Override
    public Outcome upsert(String userPoolId, TestCustomer customer, String password) {
        try {
            var outcome = exists(userPoolId, customer.email()) ? Outcome.PASSWORD_UPDATED
                    : create(userPoolId, customer, password);
            // Run for a created customer too. adminCreateUser only takes a *temporary*
            // password, which leaves the user in FORCE_CHANGE_PASSWORD and unable to sign in
            // the way the rest of the harness does until a permanent one is set.
            setPermanentPassword(userPoolId, customer.email(), password);
            return outcome;
        }
        catch (CognitoIdentityProviderException ex) {
            // The password is deliberately left out: this message is printed and logged.
            throw new AuthenticationException(
                    "Failed to create/update user %s: %s".formatted(customer.email(), describe(ex)), ex);
        }
    }

    /**
     * Reads back the username Cognito actually knows a customer by.
     *
     * <p>
     * Not the email, despite {@link #upsert} being given one: the pool is created with
     * {@code UsernameAttributes: [email]}, which makes the address a sign-in <em>alias</em> and
     * leaves Cognito to generate a UUID as the username. Only the presence of a username is used
     * here, by {@link #exists}, but the value is returned rather than a boolean because the two
     * differing is worth being able to see.
     *
     * <p>
     * Package-private rather than on {@link CustomerAdministration}: nothing outside this class
     * needs it, and its own tests sit in this package.
     *
     * @param userPoolId the pool to look in
     * @param email the address the customer signs in with
     * @return the customer's Cognito username, or empty when the pool holds no such customer
     * @throws AuthenticationException when the pool refuses the lookup
     */
    Optional<String> resolveUsername(String userPoolId, String email) {
        try {
            // Looked up by the email, which the pool resolves as a sign-in alias, and read back
            // as the username, which is the generated UUID.
            return Optional.ofNullable(client
                .adminGetUser(AdminGetUserRequest.builder().userPoolId(userPoolId).username(email).build())
                .username());
        }
        catch (UserNotFoundException ex) {
            return Optional.empty();
        }
        catch (CognitoIdentityProviderException ex) {
            throw new AuthenticationException("Failed to look up user %s: %s".formatted(email, describe(ex)), ex);
        }
    }

    private boolean exists(String userPoolId, String email) {
        return resolveUsername(userPoolId, email).isPresent();
    }

    private Outcome create(String userPoolId, TestCustomer customer, String temporaryPassword) {
        try {
            client.adminCreateUser(AdminCreateUserRequest.builder()
                .userPoolId(userPoolId)
                .username(customer.email())
                .temporaryPassword(temporaryPassword)
                .userAttributes(attributesOf(customer))
                // So the pool does not email an invitation to an address that, for a test
                // customer, is nobody's.
                .messageAction(MessageActionType.SUPPRESS)
                .build());
            return Outcome.CREATED;
        }
        catch (UsernameExistsException ex) {
            // The existence check above said otherwise, so the customer appeared between the
            // two calls -- two runs at once, most likely. Treated as the existing-user case
            // rather than as a failure, which is what the check itself is for.
            return Outcome.PASSWORD_UPDATED;
        }
    }

    /**
     * Sets the password and marks it permanent, which is what separates this from
     * {@link com.amazonaws.guidance.customersupport.testclient.auth.CognitoAdministration}:
     * there a temporary password is promoted by answering a first-login challenge, so the
     * first sign-in changes the pool. Here nothing is left for a later sign-in to do.
     */
    private void setPermanentPassword(String userPoolId, String email, String password) {
        client.adminSetUserPassword(AdminSetUserPasswordRequest.builder()
            .userPoolId(userPoolId)
            .username(email)
            .password(password)
            .permanent(true)
            .build());
    }

    /**
     * @param customer the customer being created
     * @return their attributes. The names are optional, and omitted rather than sent blank --
     * a pool that has them as required rejects a blank value
     */
    private static List<AttributeType> attributesOf(TestCustomer customer) {
        var attributes = new ArrayList<AttributeType>();
        attributes.add(attribute("email", customer.email()));
        attributes.add(attribute(CUSTOMER_ID_ATTRIBUTE, customer.customerId()));
        if (customer.givenName() != null && !customer.givenName().isBlank()) {
            attributes.add(attribute("given_name", customer.givenName()));
        }
        if (customer.familyName() != null && !customer.familyName().isBlank()) {
            attributes.add(attribute("family_name", customer.familyName()));
        }
        return attributes;
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }

    /**
     * @param ex the exception the pool raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and letting that NPE escape
     * would abort the run instead of failing the one customer
     */
    private static String describe(CognitoIdentityProviderException ex) {
        var details = ex.awsErrorDetails();
        if (details != null && details.errorMessage() != null) {
            return details.errorMessage();
        }
        return ex.getMessage();
    }

    @Override
    public void close() {
        client.close();
    }
}
