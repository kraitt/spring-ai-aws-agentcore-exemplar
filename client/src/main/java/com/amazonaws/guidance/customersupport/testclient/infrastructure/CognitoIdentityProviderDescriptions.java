package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.DescribeUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.DescribeUserPoolRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ResourceNotFoundException;

import java.util.Optional;

/** Describes pools and clients through the Cognito SDK. */
public class CognitoIdentityProviderDescriptions implements CognitoDescriptions {

    private final CognitoIdentityProviderClient client;

    public CognitoIdentityProviderDescriptions(CognitoIdentityProviderClient client) {
        this.client = client;
    }

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    public static CognitoIdentityProviderDescriptions forRegion(String region, String profile) {
        var builder = CognitoIdentityProviderClient.builder().region(Region.of(region));
        builder.credentialsProvider(profile == null || profile.isBlank() ? DefaultCredentialsProvider.create()
                : ProfileCredentialsProvider.create(profile));
        return new CognitoIdentityProviderDescriptions(builder.build());
    }

    @Override
    public Optional<UserPool> describeUserPool(String userPoolId) {
        try {
            var pool = client.describeUserPool(DescribeUserPoolRequest.builder().userPoolId(userPoolId).build())
                .userPool();
            return Optional.of(new UserPool(pool.name()));
        }
        catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
        catch (CognitoIdentityProviderException ex) {
            throw new ResourceLookupException(describe(ex), ex);
        }
    }

    @Override
    public Optional<AppClient> describeAppClient(String userPoolId, String clientId) {
        try {
            var appClient = client
                .describeUserPoolClient(
                        DescribeUserPoolClientRequest.builder().userPoolId(userPoolId).clientId(clientId).build())
                .userPoolClient();
            return Optional.of(new AppClient(appClient.clientName(), appClient.explicitAuthFlowsAsStrings()));
        }
        catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
        catch (CognitoIdentityProviderException ex) {
            throw new ResourceLookupException(describe(ex), ex);
        }
    }

    /**
     * @param ex the exception the pool raised
     * @return the most specific message available. {@code awsErrorDetails()} is null on
     * exceptions that never went through the SDK's unmarshaller, and an NPE here would abort
     * the run rather than reporting the check as failed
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
