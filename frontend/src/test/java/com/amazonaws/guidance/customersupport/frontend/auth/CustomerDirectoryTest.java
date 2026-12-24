package com.amazonaws.guidance.customersupport.frontend.auth;

import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeCognitoIdentityProviderClient;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers reading the customer id the supervisor files memory under.
 *
 * <p>
 * It has to be this value and not the username: {@code SupervisorAgent.conversationId()} builds
 * its {@code actor:session} pair from {@code custom:customer_id}, so an actor derived any other
 * way would address a namespace nothing has ever been written to. The email in particular is an
 * alias in this pool rather than the username, which makes it an easy wrong answer.
 */
class CustomerDirectoryTest {

    private final FakeCognitoIdentityProviderClient cognito = new FakeCognitoIdentityProviderClient();

    private final CustomerDirectory directory = new CustomerDirectory(cognito);

    @Test
    void readsTheCustomerIdTheAgentFilesMemoryUnder() {
        cognito.describing("8c7e-uuid-username", "custom:customer_id", "CUST001");

        assertThat(directory.customerId("access-token")).contains("CUST001");
    }

    @Test
    void presentsTheTokenAsTheCredential() {
        cognito.describing("8c7e-uuid-username", "custom:customer_id", "CUST001");

        directory.customerId("access-token");

        assertThat(cognito.lastGetUserRequest().accessToken()).isEqualTo("access-token");
    }

    /**
     * A customer the pool holds no customer id for. Empty rather than a guess: falling back to
     * the username would query a namespace no record has been written to and report it as an
     * empty memory.
     */
    @Test
    void hasNoCustomerIdWhenThePoolHoldsNone() {
        cognito.describing("8c7e-uuid-username", "given_name", "Ada");

        assertThat(directory.customerId("access-token")).isEmpty();
    }

    /**
     * Sign-in must survive this. The lookup is an extra round trip on top of an authentication
     * that has already succeeded, and failing the whole sign-in because the panel would have
     * nothing to show trades a working conversation for a missing side feature.
     */
    @Test
    void hasNoCustomerIdWhenThePoolWillNotSay() {
        cognito.failingWith(NotAuthorizedException.builder().message("Access Token has expired").build());

        assertThat(directory.customerId("access-token")).isEmpty();
    }

}
