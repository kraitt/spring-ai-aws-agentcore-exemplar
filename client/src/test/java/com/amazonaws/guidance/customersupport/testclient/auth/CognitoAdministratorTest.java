package com.amazonaws.guidance.customersupport.testclient.auth;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminInitiateAuthRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminInitiateAuthResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminRespondToAuthChallengeRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminRespondToAuthChallengeResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ChallengeNameType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CognitoAdministratorTest {

    private static final String POOL = "eu-west-1_abc123";

    private final CognitoIdentityProviderClient client = mock(CognitoIdentityProviderClient.class);

    private final CognitoAdministrator administrator = new CognitoAdministrator(client);

    private static AdminInitiateAuthResponse tokenResponse(String token) {
        return AdminInitiateAuthResponse.builder()
                .authenticationResult(AuthenticationResultType.builder().accessToken(token).build())
                .build();
    }

    @Test
    void createsAUserWithoutEmailingThem() {
        var captor = ArgumentCaptor.forClass(AdminCreateUserRequest.class);
        when(client.adminCreateUser(captor.capture())).thenReturn(AdminCreateUserResponse.builder().build());

        var outcome = administrator.createTestUser(POOL, "a@example.com", "temp-pw");

        assertThat(outcome).isEqualTo(CognitoAdministration.TestUser.CREATED);
        var request = captor.getValue();
        assertThat(request.userPoolId()).isEqualTo(POOL);
        assertThat(request.username()).isEqualTo("a@example.com");
        assertThat(request.temporaryPassword()).isEqualTo("temp-pw");
        assertThat(request.messageAction()).isEqualTo(MessageActionType.SUPPRESS);
    }

    @Test
    void createsNoAttributesTheAgentsWouldNeed() {
        var captor = ArgumentCaptor.forClass(AdminCreateUserRequest.class);
        when(client.adminCreateUser(captor.capture())).thenReturn(AdminCreateUserResponse.builder().build());

        administrator.createTestUser(POOL, "a@example.com", "temp-pw");

        // The gap matters: the agents resolve who is calling from custom:customer_id, so a
        // user created this way signs in and is then nobody.
        assertThat(captor.getValue().hasUserAttributes()).isFalse();
    }

    @Test
    void treatsAnExistingUserAsSuccess() {
        when(client.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(UsernameExistsException.builder().message("User account already exists").build());

        assertThat(administrator.createTestUser(POOL, "a@example.com", "temp-pw"))
                .isEqualTo(CognitoAdministration.TestUser.ALREADY_EXISTED);
    }

    @Test
    void reportsAnyOtherCreationFailure() {
        when(client.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(NotAuthorizedException.builder().message("Access denied").build());

        assertThatThrownBy(() -> administrator.createTestUser(POOL, "a@example.com", "temp-pw"))
                .isInstanceOf(AuthenticationException.class)
                .hasMessageContaining("Failed to create test user a@example.com")
                .hasMessageContaining("Access denied");
    }

    @Test
    void signsInThroughTheAdminFlow() {
        var captor = ArgumentCaptor.forClass(AdminInitiateAuthRequest.class);
        when(client.adminInitiateAuth(captor.capture())).thenReturn(tokenResponse("token-abc"));

        var signIn = administrator.signIn(POOL, "client-1", "a@example.com", "pw");

        assertThat(signIn.accessToken()).isEqualTo("token-abc");
        assertThat(signIn.passwordSetPermanently()).isFalse();
        var request = captor.getValue();
        // The pool id and the flow are what separate this from CognitoAuthenticator, which
        // signs in through the app client alone with USER_PASSWORD_AUTH.
        assertThat(request.userPoolId()).isEqualTo(POOL);
        assertThat(request.clientId()).isEqualTo("client-1");
        assertThat(request.authFlow()).isEqualTo(AuthFlowType.ADMIN_NO_SRP_AUTH);
        assertThat(request.authParameters()).containsEntry("USERNAME", "a@example.com").containsEntry("PASSWORD", "pw");
    }

    @Test
    void answersTheFirstLoginChallengeWithTheSamePassword() {
        when(client.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(AdminInitiateAuthResponse.builder()
                        .challengeName(ChallengeNameType.NEW_PASSWORD_REQUIRED)
                        .session("a-session")
                        .build());
        var captor = ArgumentCaptor.forClass(AdminRespondToAuthChallengeRequest.class);
        when(client.adminRespondToAuthChallenge(captor.capture()))
                .thenReturn(AdminRespondToAuthChallengeResponse.builder()
                        .authenticationResult(AuthenticationResultType.builder().accessToken("token-after").build())
                        .build());

        var signIn = administrator.signIn(POOL, "client-1", "a@example.com", "pw");

        assertThat(signIn.accessToken()).isEqualTo("token-after");
        // Reported so the caller can say the password has just been made permanent, which is
        // the one lasting effect of signing in this way.
        assertThat(signIn.passwordSetPermanently()).isTrue();
        var request = captor.getValue();
        assertThat(request.session()).isEqualTo("a-session");
        assertThat(request.challengeName()).isEqualTo(ChallengeNameType.NEW_PASSWORD_REQUIRED);
        assertThat(request.challengeResponses()).containsEntry("USERNAME", "a@example.com")
                .containsEntry("PASSWORD", "pw")
                .containsEntry("NEW_PASSWORD", "pw");
    }

    @Test
    void doesNotAnswerAChallengeItCannot() {
        // MFA, for one: only NEW_PASSWORD_REQUIRED is answered, and anything else is reported
        // as having returned no tokens.
        when(client.adminInitiateAuth(any(AdminInitiateAuthRequest.class))).thenReturn(AdminInitiateAuthResponse
                .builder().challengeName(ChallengeNameType.SOFTWARE_TOKEN_MFA).session("a-session").build());

        assertThatThrownBy(() -> administrator.signIn(POOL, "client-1", "a@example.com", "pw"))
                .isInstanceOf(AuthenticationException.class)
                .hasMessageContaining("Authentication did not return tokens")
                .hasMessageContaining("SOFTWARE_TOKEN_MFA");
        verify(client, never()).adminRespondToAuthChallenge(any(AdminRespondToAuthChallengeRequest.class));
    }

    @Test
    void reportsAChallengeAnswerThatStillCarriedNoToken() {
        when(client.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(AdminInitiateAuthResponse.builder()
                        .challengeName(ChallengeNameType.NEW_PASSWORD_REQUIRED)
                        .session("a-session")
                        .build());
        when(client.adminRespondToAuthChallenge(any(AdminRespondToAuthChallengeRequest.class)))
                .thenReturn(AdminRespondToAuthChallengeResponse.builder()
                        .challengeName(ChallengeNameType.SOFTWARE_TOKEN_MFA)
                        .build());

        assertThatThrownBy(() -> administrator.signIn(POOL, "client-1", "a@example.com", "pw"))
                .isInstanceOf(AuthenticationException.class)
                .hasMessageContaining("Authentication did not return tokens");
    }

    @Test
    void wrapsARejectedLoginWithoutLeakingThePassword() {
        when(client.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenThrow(NotAuthorizedException.builder().message("Incorrect username or password.").build());

        assertThatThrownBy(() -> administrator.signIn(POOL, "client-1", "a@example.com", "hunter2"))
                .isInstanceOf(AuthenticationException.class)
                .hasMessageContaining("a@example.com")
                .hasMessageNotContaining("hunter2");
    }
}
