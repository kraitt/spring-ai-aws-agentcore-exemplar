package com.amazonaws.guidance.customersupport.testclient.users;

import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CognitoCustomerAdministratorTest {

    private static final String POOL = "eu-west-1_abc123";

    private static final TestCustomer CUSTOMER = new TestCustomer("mateo_jackson@example.com", "cust001", "Mateo",
            "Jackson");

    /** What Cognito generates as the username when the email is only a sign-in alias. */
    private static final String COGNITO_USERNAME = "82d5e474-a011-706d-96af-e116578b6e3f";

    private final CognitoIdentityProviderClient client = mock(CognitoIdentityProviderClient.class);

    private final CognitoCustomerAdministrator administrator = new CognitoCustomerAdministrator(client);

    /**
     * Answers the existence check with "no such user", the state a fresh pool is in. Nothing
     * else is stubbed: the administrator reads none of those responses, so the mock's default
     * is answer enough.
     */
    private void poolDoesNotHoldTheCustomer() {
        when(client.adminGetUser(any(AdminGetUserRequest.class)))
            .thenThrow(UserNotFoundException.builder().message("User does not exist.").build());
    }

    /**
     * Answers with the response a pool that holds the customer actually sends: the username is
     * the generated UUID, not the email the lookup used. The pool has
     * {@code UsernameAttributes: [email]}, which makes the address a sign-in alias, and the UUID
     * is what the access token's {@code username} claim carries.
     */
    private void poolAlreadyHoldsTheCustomer() {
        when(client.adminGetUser(any(AdminGetUserRequest.class)))
            .thenReturn(AdminGetUserResponse.builder().username(COGNITO_USERNAME).build());
    }

    private static Map<String, String> attributesOf(AdminCreateUserRequest request) {
        return request.userAttributes().stream().collect(Collectors.toMap(AttributeType::name, AttributeType::value));
    }

    @Test
    void createsACustomerTheAgentsCanResolve() {
        poolDoesNotHoldTheCustomer();
        var captor = ArgumentCaptor.forClass(AdminCreateUserRequest.class);
        when(client.adminCreateUser(captor.capture())).thenReturn(AdminCreateUserResponse.builder().build());

        var outcome = administrator.upsert(POOL, CUSTOMER, "TestPassword123!");

        assertThat(outcome).isEqualTo(CustomerAdministration.Outcome.CREATED);
        var request = captor.getValue();
        assertThat(request.userPoolId()).isEqualTo(POOL);
        assertThat(request.username()).isEqualTo("mateo_jackson@example.com");
        // custom:customer_id is the point of this mode: it is how every agent resolves who is
        // calling, and the attributeless user --create-test-user makes has none.
        assertThat(attributesOf(request)).containsEntry("email", "mateo_jackson@example.com")
            .containsEntry("custom:customer_id", "cust001")
            .containsEntry("given_name", "Mateo")
            .containsEntry("family_name", "Jackson");
        // So the pool does not email an invitation to an address that is nobody's.
        assertThat(request.messageAction()).isEqualTo(MessageActionType.SUPPRESS);
    }

    @Test
    void omitsNamesThatWereNotGiven() {
        poolDoesNotHoldTheCustomer();
        var captor = ArgumentCaptor.forClass(AdminCreateUserRequest.class);
        when(client.adminCreateUser(captor.capture())).thenReturn(AdminCreateUserResponse.builder().build());

        administrator.upsert(POOL, new TestCustomer("a@example.com", "cust099", null, "  "), "TestPassword123!");

        // Sent blank rather than omitted, a pool that has them as required rejects the whole
        // create.
        assertThat(attributesOf(captor.getValue())).containsOnlyKeys("email", "custom:customer_id");
    }

    @Test
    void leavesACreatedCustomerWithAPermanentPassword() {
        poolDoesNotHoldTheCustomer();
        var captor = ArgumentCaptor.forClass(AdminSetUserPasswordRequest.class);
        when(client.adminSetUserPassword(captor.capture())).thenReturn(AdminSetUserPasswordResponse.builder().build());

        administrator.upsert(POOL, CUSTOMER, "TestPassword123!");

        // Without this the user sits in FORCE_CHANGE_PASSWORD and cannot sign in the way the
        // rest of the harness does -- adminCreateUser only takes a temporary password.
        var request = captor.getValue();
        assertThat(request.username()).isEqualTo("mateo_jackson@example.com");
        assertThat(request.password()).isEqualTo("TestPassword123!");
        assertThat(request.permanent()).isTrue();
    }

    @Test
    void resetsThePasswordOfACustomerAlreadyThere() {
        poolAlreadyHoldsTheCustomer();

        var outcome = administrator.upsert(POOL, CUSTOMER, "TestPassword123!");

        assertThat(outcome).isEqualTo(CustomerAdministration.Outcome.PASSWORD_UPDATED);
        // Running this again is how a forgotten password is recovered, and the only way: a
        // password cannot be read back out of Cognito.
        verify(client).adminSetUserPassword(any(AdminSetUserPasswordRequest.class));
        verify(client, never()).adminCreateUser(any(AdminCreateUserRequest.class));
    }

    @Test
    void treatsACustomerCreatedUnderneathItAsExisting() {
        when(client.adminGetUser(any(AdminGetUserRequest.class)))
            .thenThrow(UserNotFoundException.builder().message("User does not exist.").build());
        when(client.adminCreateUser(any(AdminCreateUserRequest.class)))
            .thenThrow(UsernameExistsException.builder().message("User account already exists").build());
        when(client.adminSetUserPassword(any(AdminSetUserPasswordRequest.class)))
            .thenReturn(AdminSetUserPasswordResponse.builder().build());

        // Two runs at once. The password is still set, so the outcome is the same as if the
        // existence check had seen them.
        assertThat(administrator.upsert(POOL, CUSTOMER, "TestPassword123!"))
            .isEqualTo(CustomerAdministration.Outcome.PASSWORD_UPDATED);
        verify(client).adminSetUserPassword(any(AdminSetUserPasswordRequest.class));
    }

    @Test
    void resolvesTheGeneratedUsernameRatherThanTheEmailItLookedUpBy() {
        poolAlreadyHoldsTheCustomer();
        var captor = ArgumentCaptor.forClass(AdminGetUserRequest.class);

        var username = administrator.resolveUsername(POOL, "mateo_jackson@example.com");
        verify(client).adminGetUser(captor.capture());

        // Looked up by the alias, read back as the username. The two differ because the pool
        // has UsernameAttributes: [email], and it is the value coming back that an access
        // token's username claim carries.
        assertThat(captor.getValue().username()).isEqualTo("mateo_jackson@example.com");
        assertThat(username).contains(COGNITO_USERNAME);
    }

    @Test
    void resolvesNoUsernameForACustomerThePoolDoesNotHold() {
        poolDoesNotHoldTheCustomer();

        assertThat(administrator.resolveUsername(POOL, "nobody@example.com")).isEmpty();
    }

    @Test
    void reportsARefusalWithoutLeakingThePassword() {
        poolDoesNotHoldTheCustomer();
        when(client.adminCreateUser(any(AdminCreateUserRequest.class)))
            .thenThrow(InvalidPasswordException.builder().message("Password does not conform to policy").build());

        assertThatThrownBy(() -> administrator.upsert(POOL, CUSTOMER, "hunter2"))
            .isInstanceOf(AuthenticationException.class)
            .hasMessageContaining("Failed to create/update user mateo_jackson@example.com")
            .hasMessageContaining("Password does not conform to policy")
            .hasMessageNotContaining("hunter2");
    }
}
