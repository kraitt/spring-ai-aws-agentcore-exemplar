package com.amazonaws.guidance.customersupport.frontend.auth;

import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.testsupport.FakeCognitoIdentityProviderClient;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CognitoSignInTest {

    private static final DeploymentOutputs OUTPUTS = new DeploymentOutputs("eu-west-1", "client-1",
            "arn:aws:bedrock-agentcore:eu-west-1:1:runtime/supervisor-1", Optional.empty(), Optional.empty(), Optional.empty());

    private final FakeCognitoIdentityProviderClient cognito = new FakeCognitoIdentityProviderClient();

    private final CognitoSignIn signIn = new CognitoSignIn(cognito, OUTPUTS);

    @Test
    void returnsTheTokensThePoolIssued() {
        cognito.issuing("access-1", "refresh-1", 3600);

        var tokens = signIn.signIn("ada@example.com", "secret");

        assertThat(tokens.accessToken()).isEqualTo("access-1");
        assertThat(tokens.refreshToken()).isEqualTo("refresh-1");
        assertThat(tokens.expiresAt()).isAfter(Instant.now().plusSeconds(3500));
    }

    @Test
    void sendsTheUserPasswordFlowWithTheConfiguredClient() {
        cognito.issuing("access-1", "refresh-1", 3600);

        signIn.signIn("ada@example.com", "secret");

        var request = cognito.lastRequest();
        assertThat(request.clientId()).isEqualTo("client-1");
        assertThat(request.authFlow()).isEqualTo(AuthFlowType.USER_PASSWORD_AUTH);
        assertThat(request.authParameters()).containsEntry("USERNAME", "ada@example.com")
                .containsEntry("PASSWORD", "secret");
    }

    @Test
    void reportsRejectionWithoutEchoingThePassword() {
        cognito.failingWith(NotAuthorizedException.builder().message("Incorrect username or password.").build());

        assertThatThrownBy(() -> signIn.signIn("ada@example.com", "hunter2"))
                .isInstanceOf(AuthenticationFailedException.class)
                .hasMessageContaining("Incorrect username or password.")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void treatsAChallengeAsAFailure() {
        // There is no way to answer a challenge here, so naming it is the most useful
        // thing the failure can do.
        cognito.challengingWith("NEW_PASSWORD_REQUIRED");

        assertThatThrownBy(() -> signIn.signIn("ada@example.com", "secret"))
                .isInstanceOf(AuthenticationFailedException.class)
                .hasMessageContaining("NEW_PASSWORD_REQUIRED");
    }

    @Test
    void refreshKeepsTheRefreshTokenThePoolDidNotReissue() {
        // REFRESH_TOKEN_AUTH answers with an access token only.
        cognito.issuing("access-2", null, 3600);
        var current = new CognitoTokens("access-1", "refresh-1", Instant.now());

        var refreshed = signIn.refresh(current);

        assertThat(refreshed.accessToken()).isEqualTo("access-2");
        assertThat(refreshed.refreshToken()).isEqualTo("refresh-1");
        assertThat(cognito.lastRequest().authFlow()).isEqualTo(AuthFlowType.REFRESH_TOKEN_AUTH);
        assertThat(cognito.lastRequest().authParameters()).containsEntry("REFRESH_TOKEN", "refresh-1");
    }

    @Test
    void reportsARefreshTokenThePoolNoLongerHonours() {
        cognito.failingWith(NotAuthorizedException.builder().message("Refresh Token has expired").build());

        assertThatThrownBy(() -> signIn.refresh(new CognitoTokens("access-1", "refresh-1", Instant.now())))
                .isInstanceOf(AuthenticationFailedException.class)
                .hasMessageContaining("Token refresh failed");
    }

    @Test
    void knowsWhenTheAccessTokenIsAboutToExpire() {
        var expiringSoon = new CognitoTokens("access-1", "refresh-1", Instant.now().plusSeconds(30));
        var fresh = new CognitoTokens("access-1", "refresh-1", Instant.now().plusSeconds(3600));

        assertThat(expiringSoon.expiresWithin(Duration.ofSeconds(60))).isTrue();
        assertThat(fresh.expiresWithin(Duration.ofSeconds(60))).isFalse();
    }

}
