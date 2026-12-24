package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Checks that the deployed user pool and app client are the ones the harvested configuration
 * names, and that the client allows the auth flow the tests sign in with.
 *
 * <p>
 * Each check stops at the first issue it finds: without a pool there is nothing to describe a
 * client against, so continuing would only add issues that follow from the first one.
 */
@Component
public class CognitoValidator {

    /**
     * The auth flows either of which lets the tests sign a user in.
     * <p>
     * These are the <em>admin</em> flows, which is what {@code --verify-authentication} signs
     * in with ({@code AdminInitiateAuth}). The scenarios and the other checks instead go
     * through {@link
     * com.amazonaws.guidance.customersupport.testclient.auth.CognitoAuthenticator}, which
     * calls {@code InitiateAuth} with {@code USER_PASSWORD_AUTH} and so needs
     * {@code ALLOW_USER_PASSWORD_AUTH}. That flow is deliberately not required here: a pool
     * that satisfies this check but not the scenarios' login should show up as a failed
     * scenario, which names the actual problem, rather than as a failed deployment check.
     */
    private static final List<String> REQUIRED_AUTH_FLOWS = List.of("ADMIN_NO_SRP_AUTH",
            "ALLOW_ADMIN_USER_PASSWORD_AUTH");

    private final CognitoReporter reporter;

    public CognitoValidator(CognitoReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param descriptions the reader to describe the pool and client through
     * @param config the harvested configuration naming them
     * @return the issues found, empty when Cognito is configured as the tests need it
     */
    public List<String> validate(CognitoDescriptions descriptions, SetupConfig config) {
        var userPoolId = config.value(StackOutput.COGNITO_USER_POOL).orElse(null);
        if (userPoolId == null) {
            return List.of("User Pool ID not found in configuration");
        }
        var clientId = config.value(StackOutput.COGNITO_CLIENT).orElse(null);
        if (clientId == null) {
            return List.of("App Client ID not found in configuration");
        }

        try {
            var pool = descriptions.describeUserPool(userPoolId);
            if (pool.isEmpty()) {
                return List.of("User Pool not found: " + userPoolId);
            }
            reporter.userPoolFound(pool.get().name());
        }
        catch (ResourceLookupException ex) {
            return List.of("Failed to check User Pool: " + ex.getMessage());
        }

        CognitoDescriptions.AppClient appClient;
        try {
            var described = descriptions.describeAppClient(userPoolId, clientId);
            if (described.isEmpty()) {
                return List.of("App Client not found: " + clientId);
            }
            appClient = described.get();
        }
        catch (ResourceLookupException ex) {
            return List.of("Failed to check App Client: " + ex.getMessage());
        }

        reporter.appClientFound(appClient.name(), appClient.authFlows());
        if (appClient.authFlows().stream().noneMatch(REQUIRED_AUTH_FLOWS::contains)) {
            return List.of("App Client missing required auth flow: %s".formatted(String.join(" or ",
                    REQUIRED_AUTH_FLOWS)));
        }
        return List.of();
    }
}
