package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.CognitoDescriptions.AppClient;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.CognitoDescriptions.UserPool;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class CognitoValidatorTest {

    private static final String POOL_ID = "eu-west-1_abc123";

    private static final String CLIENT_ID = "client-1";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CognitoValidator validator = new CognitoValidator(
            new CognitoReporter(new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8))));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return a configuration naming both Cognito resources, as a complete setup run leaves it */
    private static SetupConfig deployedCognito() {
        return SetupConfig.of("eu-west-1",
                Map.of(StackOutput.COGNITO_USER_POOL, POOL_ID, StackOutput.COGNITO_CLIENT, CLIENT_ID));
    }

    /** @return a reader answering as a healthy deployment would, with the given auth flows */
    private static CognitoDescriptions describing(List<String> authFlows) {
        return describing(id -> Optional.of(new UserPool("customer-support-pool")),
                (poolId, clientId) -> Optional.of(new AppClient("customer-support-client", authFlows)));
    }

    private static CognitoDescriptions describing(Function<String, Optional<UserPool>> pool,
            BiFunction<String, String, Optional<AppClient>> client) {
        return new CognitoDescriptions() {
            @Override
            public Optional<UserPool> describeUserPool(String userPoolId) {
                return pool.apply(userPoolId);
            }

            @Override
            public Optional<AppClient> describeAppClient(String userPoolId, String clientId) {
                return client.apply(userPoolId, clientId);
            }
        };
    }

    @Test
    void passesAPoolWhoseClientAllowsAdminAuth() {
        var issues = validator.validate(describing(List.of("ALLOW_ADMIN_USER_PASSWORD_AUTH", "ALLOW_REFRESH_TOKEN_AUTH")),
                deployedCognito());

        assertThat(issues).isEmpty();
        assertThat(output()).contains("  User Pool: customer-support-pool")
            .contains("  App Client: customer-support-client")
            .contains("  Auth Flows: ALLOW_ADMIN_USER_PASSWORD_AUTH, ALLOW_REFRESH_TOKEN_AUTH");
    }

    @Test
    void passesAClientDeclaringTheLegacyAdminFlow() {
        assertThat(validator.validate(describing(List.of("ADMIN_NO_SRP_AUTH")), deployedCognito())).isEmpty();
    }

    @Test
    void failsAClientWithoutAnAdminAuthFlow() {
        var issues = validator.validate(describing(List.of("ALLOW_USER_PASSWORD_AUTH")), deployedCognito());

        assertThat(issues).containsExactly(
                "App Client missing required auth flow: ADMIN_NO_SRP_AUTH or ALLOW_ADMIN_USER_PASSWORD_AUTH");
        // The flows are reported either way: the reader needs to see what the client allows.
        assertThat(output()).contains("  Auth Flows: ALLOW_USER_PASSWORD_AUTH");
    }

    @Test
    void failsAClientDeclaringNoFlowsAtAll() {
        assertThat(validator.validate(describing(List.of()), deployedCognito())).hasSize(1);
    }

    @Test
    void failsWhenTheConfigurationNamesNoUserPool() {
        var withoutPool = SetupConfig.of("eu-west-1", Map.of(StackOutput.COGNITO_CLIENT, CLIENT_ID));

        var issues = validator.validate(describing(List.of("ADMIN_NO_SRP_AUTH")), withoutPool);

        assertThat(issues).containsExactly("User Pool ID not found in configuration");
        // Nothing was described, so nothing was reported.
        assertThat(output()).isEmpty();
    }

    @Test
    void failsWhenTheConfigurationNamesNoAppClient() {
        var withoutClient = SetupConfig.of("eu-west-1", Map.of(StackOutput.COGNITO_USER_POOL, POOL_ID));

        assertThat(validator.validate(describing(List.of("ADMIN_NO_SRP_AUTH")), withoutClient))
            .containsExactly("App Client ID not found in configuration");
    }

    @Test
    void failsWhenThePoolDoesNotExist() {
        var absent = describing(id -> Optional.empty(), (poolId, clientId) -> {
            throw new AssertionError("the client should not be described without a pool");
        });

        assertThat(validator.validate(absent, deployedCognito())).containsExactly("User Pool not found: " + POOL_ID);
    }

    @Test
    void failsWhenTheAppClientDoesNotExist() {
        var noClient = describing(id -> Optional.of(new UserPool("customer-support-pool")),
                (poolId, clientId) -> Optional.empty());

        assertThat(validator.validate(noClient, deployedCognito()))
            .containsExactly("App Client not found: " + CLIENT_ID);
    }

    @Test
    void reportsAPoolThatCouldNotBeDescribed() {
        var failing = describing(id -> {
            throw new ResourceLookupException("User is not authorized to perform: cognito-idp:DescribeUserPool");
        }, (poolId, clientId) -> {
            throw new AssertionError("the client should not be described after the pool failed");
        });

        assertThat(validator.validate(failing, deployedCognito())).containsExactly(
                "Failed to check User Pool: User is not authorized to perform: cognito-idp:DescribeUserPool");
    }

    @Test
    void reportsAnAppClientThatCouldNotBeDescribed() {
        var failing = describing(id -> Optional.of(new UserPool("customer-support-pool")), (poolId, clientId) -> {
            throw new ResourceLookupException("Rate exceeded");
        });

        assertThat(validator.validate(failing, deployedCognito()))
            .containsExactly("Failed to check App Client: Rate exceeded");
    }

    @Test
    void describesTheClientAgainstThePoolTheConfigurationNames() {
        var described = new ArrayList<String>();
        var recording = describing(id -> {
            described.add("pool:" + id);
            return Optional.of(new UserPool("customer-support-pool"));
        }, (poolId, clientId) -> {
            described.add("client:%s@%s".formatted(clientId, poolId));
            return Optional.of(new AppClient("customer-support-client", List.of("ADMIN_NO_SRP_AUTH")));
        });

        validator.validate(recording, deployedCognito());

        assertThat(described).containsExactly("pool:" + POOL_ID, "client:%s@%s".formatted(CLIENT_ID, POOL_ID));
    }
}
