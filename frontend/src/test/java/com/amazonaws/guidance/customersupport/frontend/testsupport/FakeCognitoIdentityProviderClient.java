package com.amazonaws.guidance.customersupport.frontend.testsupport;

import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthResponse;

import java.util.ArrayList;
import java.util.List;

/**
 * User pool stand-in for {@code InitiateAuth}. It records the requests it was handed so tests
 * can assert on the flow and parameters, and answers with whatever the test registered.
 *
 * <p>
 * Shaped after the fake of the same name in the supervisor agent's tests.
 */
public class FakeCognitoIdentityProviderClient implements CognitoIdentityProviderClient {

    private final List<InitiateAuthRequest> requests = new ArrayList<>();

    private final List<GetUserRequest> getUserRequests = new ArrayList<>();

    private InitiateAuthResponse response = InitiateAuthResponse.builder().build();

    private GetUserResponse user = GetUserResponse.builder().build();

    private RuntimeException failure;

    /**
     * Registers the tokens the pool should issue.
     * @param accessToken the access token to answer with
     * @param refreshToken the refresh token to answer with, null for the refresh flow, which
     * does not reissue one
     * @param expiresInSeconds the access token's lifetime
     */
    public FakeCognitoIdentityProviderClient issuing(String accessToken, String refreshToken, int expiresInSeconds) {
        this.response = InitiateAuthResponse.builder()
                .authenticationResult(AuthenticationResultType.builder()
                        .accessToken(accessToken)
                        .refreshToken(refreshToken)
                        .expiresIn(expiresInSeconds)
                        .build())
                .build();
        return this;
    }

    /** Makes the pool answer with a challenge rather than tokens. */
    public FakeCognitoIdentityProviderClient challengingWith(String challengeName) {
        this.response = InitiateAuthResponse.builder().challengeName(challengeName).build();
        return this;
    }

    /** Makes every subsequent call fail with {@code failure}. */
    public FakeCognitoIdentityProviderClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** @return the last request the pool was called with */
    public InitiateAuthRequest lastRequest() {
        return requests.getLast();
    }

    /** @return every request the pool was called with, in order */
    public List<InitiateAuthRequest> requests() {
        return List.copyOf(requests);
    }

    /**
     * Registers the user {@code GetUser} should describe.
     * @param username the pool's own username, a UUID in this pool rather than the email
     * @param attributes the attribute names and values, in pairs
     */
    public FakeCognitoIdentityProviderClient describing(String username, String... attributes) {
        var types = new ArrayList<AttributeType>();
        for (int i = 0; i < attributes.length; i += 2) {
            types.add(AttributeType.builder().name(attributes[i]).value(attributes[i + 1]).build());
        }
        this.user = GetUserResponse.builder().username(username).userAttributes(types).build();
        return this;
    }

    /** @return the last request {@code GetUser} was called with */
    public GetUserRequest lastGetUserRequest() {
        return getUserRequests.getLast();
    }

    @Override
    public InitiateAuthResponse initiateAuth(InitiateAuthRequest request) {
        requests.add(request);
        if (failure != null) {
            throw failure;
        }
        return response;
    }

    @Override
    public GetUserResponse getUser(GetUserRequest request) {
        getUserRequests.add(request);
        if (failure != null) {
            throw failure;
        }
        return user;
    }

    @Override
    public String serviceName() {
        return CognitoIdentityProviderClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
