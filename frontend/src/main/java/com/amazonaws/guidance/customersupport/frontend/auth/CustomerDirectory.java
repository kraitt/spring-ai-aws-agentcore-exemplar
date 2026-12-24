package com.amazonaws.guidance.customersupport.frontend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;

import java.util.Optional;

/**
 * Reads the customer id the supervisor files this customer's memory under.
 *
 * <p>
 * It has to be {@code custom:customer_id} and nothing else. {@code SupervisorAgent} builds its
 * {@code actor:session} conversation id from that attribute, and the actor half is what names
 * every long term namespace -- so an actor derived any other way addresses a namespace nothing
 * has ever been written to, and the panel reports a customer the assistant remembers nothing
 * about. The email is a particularly easy wrong answer: this pool uses it as an alias, and the
 * pool's own username is a UUID.
 *
 * <p>
 * {@code GetUser} authenticates with the access token rather than with an AWS identity, which
 * is why the anonymous client this shares with {@link CognitoSignIn} can make the call.
 */
@Component
public class CustomerDirectory {

    private static final Logger log = LoggerFactory.getLogger(CustomerDirectory.class);

    private static final String CUSTOMER_ID_ATTRIBUTE = "custom:customer_id";

    private final CognitoIdentityProviderClient client;

    public CustomerDirectory(CognitoIdentityProviderClient client) {
        this.client = client;
    }

    /**
     * @param accessToken the signed-in customer's access token
     * @return the customer id the pool holds, empty when it holds none or will not say
     * <p>
     * Best effort by design. This is an extra round trip on top of an authentication that has
     * already succeeded, and it is only the memory panel that needs the answer -- failing a
     * sign-in because a side feature would have nothing to show is the worse trade.
     */
    public Optional<String> customerId(String accessToken) {
        try {
            return client.getUser(request -> request.accessToken(accessToken))
                    .userAttributes()
                    .stream()
                    .filter(attribute -> CUSTOMER_ID_ATTRIBUTE.equals(attribute.name()))
                    .map(attribute -> attribute.value())
                    .filter(value -> value != null && !value.isBlank())
                    .findFirst();
        }
        catch (CognitoIdentityProviderException ex) {
            log.info("Could not read the customer id from the pool: {}", ex.getMessage());
            return Optional.empty();
        }
    }

}
