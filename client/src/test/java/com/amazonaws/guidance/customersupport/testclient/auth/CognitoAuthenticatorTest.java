package com.amazonaws.guidance.customersupport.testclient.auth;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CognitoAuthenticatorTest {

    private final CognitoIdentityProviderClient client = mock(CognitoIdentityProviderClient.class);

    private final CognitoAuthenticator authenticator = new CognitoAuthenticator(client);

    @Test
    void returnsTheAccessTokenForTheUserPasswordFlow() {
        when(client.initiateAuth(any(InitiateAuthRequest.class))).thenReturn(InitiateAuthResponse.builder()
                .authenticationResult(AuthenticationResultType.builder().accessToken("token-abc").build())
                .build());

        assertThat(authenticator.authenticate("client-1", "a@example.com", "pw")).isEqualTo("token-abc");
    }

    @Test
    void sendsTheCredentialsAsUserPasswordAuthParameters() {
        var captor = org.mockito.ArgumentCaptor.forClass(InitiateAuthRequest.class);
        when(client.initiateAuth(captor.capture())).thenReturn(InitiateAuthResponse.builder()
                .authenticationResult(AuthenticationResultType.builder().accessToken("token-abc").build())
                .build());

        authenticator.authenticate("client-1", "a@example.com", "pw");

        var request = captor.getValue();
        assertThat(request.clientId()).isEqualTo("client-1");
        assertThat(request.authFlow()).isEqualTo(AuthFlowType.USER_PASSWORD_AUTH);
        assertThat(request.authParameters()).containsEntry("USERNAME", "a@example.com").containsEntry("PASSWORD", "pw");
    }

    @Test
    void wrapsARejectedLoginWithoutLeakingThePassword() {
        when(client.initiateAuth(any(InitiateAuthRequest.class)))
                .thenThrow(NotAuthorizedException.builder().message("Incorrect username or password.").build());

        assertThatThrownBy(() -> authenticator.authenticate("client-1", "a@example.com", "hunter2"))
                .isInstanceOf(AuthenticationException.class)
                .hasMessageContaining("a@example.com")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void rejectsAChallengeResponseThatCarriesNoToken() {
        when(client.initiateAuth(any(InitiateAuthRequest.class)))
                .thenReturn(InitiateAuthResponse.builder().challengeName("NEW_PASSWORD_REQUIRED").build());

        assertThatThrownBy(() -> authenticator.authenticate("client-1", "a@example.com", "pw"))
                .isInstanceOf(AuthenticationException.class)
                .hasMessageContaining("NEW_PASSWORD_REQUIRED");
    }
}
