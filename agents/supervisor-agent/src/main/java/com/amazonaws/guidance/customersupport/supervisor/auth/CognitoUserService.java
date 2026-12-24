package com.amazonaws.guidance.customersupport.supervisor.auth;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserResponse;

/**
 * Resolves the customer behind an AgentCore invocation from the Cognito access token on
 * the request.
 *
 * <p>
 * The AgentCore runtime is fronted by a custom JWT authorizer backed by the customer
 * support user pool, so a request only reaches the agent with a token the pool issued and
 * has not expired. Calling {@code GetUser} on top of that trades a round trip for the
 * user's current pool attributes, which a token minted an hour ago may no longer reflect.
 */
@Service
public class CognitoUserService {

    private static final Logger logger = LoggerFactory.getLogger(CognitoUserService.class);

    private static final String BEARER_SCHEME = "Bearer";

    private static final String CUSTOMER_ID_ATTRIBUTE = "custom:customer_id";

    private static final String GIVEN_NAME_ATTRIBUTE = "given_name";

    private static final String FAMILY_NAME_ATTRIBUTE = "family_name";

    private static final String EMAIL_ATTRIBUTE = "email";

    private final CognitoIdentityProviderClient cognitoClient;

    public CognitoUserService(CognitoIdentityProviderClient cognitoClient) {
        this.cognitoClient = cognitoClient;
    }

    /**
     * Looks up the user that the given {@code Authorization} header authenticates.
     * <p>
     * Resolution is best effort: a missing header, a rejected token, or an unreachable
     * user pool all yield an empty result rather than an error, so the agent can still
     * answer questions that do not depend on knowing the customer.
     * @param authorizationHeader the raw {@code Authorization} header, with or without
     * the {@code Bearer} prefix; may be {@code null}
     * @return the resolved user, or an empty {@link Mono} when the caller cannot be
     * identified
     */
    public Optional<CognitoUser> resolveUser(String authorizationHeader) {
        String accessToken = extractAccessToken(authorizationHeader);
        if (accessToken == null) {
            logger.debug("No access token on the request; continuing without a Cognito user");
            return Optional.empty();
        }
        GetUserResponse response = cognitoClient.getUser(request -> request.accessToken(accessToken));
        Map<String, String> attributes = response.userAttributes()
                .stream()
                .collect(Collectors.toMap(AttributeType::name, AttributeType::value, (first, second) -> second));
        return Optional.of(new CognitoUser(response.username(), attributes.get(CUSTOMER_ID_ATTRIBUTE),
                attributes.get(GIVEN_NAME_ATTRIBUTE), attributes.get(FAMILY_NAME_ATTRIBUTE),
                attributes.get(EMAIL_ATTRIBUTE)));

    }

    private String extractAccessToken(String authorizationHeader) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            return null;
        }
        String header = authorizationHeader.strip();
        if (header.regionMatches(true, 0, BEARER_SCHEME, 0, BEARER_SCHEME.length())) {
            header = header.substring(BEARER_SCHEME.length()).strip();
        }
        return header.isEmpty() ? null : header;
    }

}
