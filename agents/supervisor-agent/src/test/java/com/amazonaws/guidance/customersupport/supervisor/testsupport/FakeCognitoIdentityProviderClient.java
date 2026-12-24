package com.amazonaws.guidance.customersupport.supervisor.testsupport;

import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserResponse;

import java.util.ArrayList;
import java.util.List;

/**
 * User pool stand-in for {@code GetUser}. It records the access tokens it was handed so
 * tests can assert on how the {@code Authorization} header was parsed before the call.
 */
public class FakeCognitoIdentityProviderClient implements CognitoIdentityProviderClient {

    private final List<String> receivedAccessTokens = new ArrayList<>();

    private GetUserResponse response = GetUserResponse.builder().username("sub-1").build();

    private RuntimeException failure;

    /** Registers the response {@code getUser} should answer with. */
    public FakeCognitoIdentityProviderClient answering(String username, AttributeType... attributes) {
        this.response = GetUserResponse.builder().username(username).userAttributes(attributes).build();
        return this;
    }

    /** Makes every subsequent lookup fail with {@code failure}. */
    public FakeCognitoIdentityProviderClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** @return the access tokens {@code GetUser} was called with, in order */
    public List<String> receivedAccessTokens() {
        return List.copyOf(receivedAccessTokens);
    }

    @Override
    public GetUserResponse getUser(GetUserRequest request) {
        receivedAccessTokens.add(request.accessToken());
        if (failure != null) {
            throw failure;
        }
        return response;
    }

    @Override
    public String serviceName() {
        return CognitoIdentityProviderClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
