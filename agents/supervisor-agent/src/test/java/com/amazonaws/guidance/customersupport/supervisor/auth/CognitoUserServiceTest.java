package com.amazonaws.guidance.customersupport.supervisor.auth;

import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeCognitoIdentityProviderClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CognitoUserServiceTest {

    private FakeCognitoIdentityProviderClient cognitoClient;

    private CognitoUserService service;

    @BeforeEach
    void setUp() {
        cognitoClient = new FakeCognitoIdentityProviderClient();
        service = new CognitoUserService(cognitoClient);
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "Bearer", "Bearer ", "bearer   ", "  Bearer  " })
    void resolvesNoUserWhenTheHeaderCarriesNoToken(String header) {
        assertThat(service.resolveUser(header)).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "Bearer " })
    void doesNotCallTheUserPoolWhenTheHeaderCarriesNoToken(String header) {
        service.resolveUser(header);

        assertThat(cognitoClient.receivedAccessTokens()).isEmpty();
    }

    @Test
    void stripsTheBearerSchemeBeforeCallingTheUserPool() {
        service.resolveUser("Bearer access-token-value");

        assertThat(cognitoClient.receivedAccessTokens()).containsExactly("access-token-value");
    }

    @ParameterizedTest
    @ValueSource(strings = { "bearer access-token-value", "BEARER access-token-value", "BeArEr access-token-value" })
    void matchesTheBearerSchemeWithoutRegardToCase(String header) {
        service.resolveUser(header);

        assertThat(cognitoClient.receivedAccessTokens()).containsExactly("access-token-value");
    }

    @Test
    void acceptsABareTokenWithNoScheme() {
        service.resolveUser("access-token-value");

        assertThat(cognitoClient.receivedAccessTokens()).containsExactly("access-token-value");
    }

    @Test
    void stripsWhitespaceSurroundingTheHeaderAndTheToken() {
        service.resolveUser("   Bearer    access-token-value   ");

        assertThat(cognitoClient.receivedAccessTokens()).containsExactly("access-token-value");
    }

    @Test
    void mapsTheUserPoolAttributesOntoTheUser() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"), attribute("given_name", "Ada"),
                attribute("family_name", "Lovelace"), attribute("email", "ada@example.com"));

        assertThat(service.resolveUser("Bearer token"))
                .contains(new CognitoUser("sub-1", "CUST-1", "Ada", "Lovelace", "ada@example.com"));
    }

    @Test
    void leavesAttributesTheUserHasNotSetAsNull() {
        cognitoClient.answering("sub-1", attribute("custom:customer_id", "CUST-1"));

        assertThat(service.resolveUser("Bearer token")).contains(new CognitoUser("sub-1", "CUST-1", null, null, null));
    }

    @Test
    void resolvesAUserEvenWhenThePoolReturnsNoAttributesAtAll() {
        cognitoClient.answering("sub-1");

        assertThat(service.resolveUser("Bearer token")).contains(new CognitoUser("sub-1", null, null, null, null));
    }

    @Test
    void keepsTheLastValueWhenThePoolRepeatsAnAttributeName() {
        cognitoClient.answering("sub-1", attribute("email", "old@example.com"), attribute("email", "new@example.com"));

        assertThat(service.resolveUser("Bearer token")).get()
                .extracting(CognitoUser::email)
                .isEqualTo("new@example.com");
    }

    /**
     * Pins current behaviour, which does not match the method's contract: the javadoc
     * promises that a rejected token yields an empty result, but nothing catches the
     * exception the SDK throws. See the note in the review that came with these tests.
     */
    @Test
    void propagatesTheFailureWhenTheUserPoolRejectsTheToken() {
        cognitoClient.failingWith(NotAuthorizedException.builder().message("Access Token has expired").build());

        assertThatThrownBy(() -> service.resolveUser("Bearer expired-token"))
                .isInstanceOf(NotAuthorizedException.class);
    }

}
