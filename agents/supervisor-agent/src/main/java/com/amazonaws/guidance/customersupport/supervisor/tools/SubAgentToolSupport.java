package com.amazonaws.guidance.customersupport.supervisor.tools;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUser;
import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriUtils;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.sts.StsClient;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The machinery every {@link SubAgentTool} shares: the AgentCore data plane client, the
 * lookups that turn configuration into a runtime ARN, and the caches in front of them.
 *
 * <p>
 * This is a single bean rather than per-tool state so the four tools share one HTTP
 * connection pool and one account lookup instead of holding four copies of each.
 */
@Component
public class SubAgentToolSupport {

    private static final Logger logger = LoggerFactory.getLogger(SubAgentToolSupport.class);

    /**
     * Sub-agents answer with a model round trip of their own on top of whatever retrieval
     * they do, so they are slow by HTTP standards; the timeout is set well above a normal HTTP
     * call to allow for it.
     */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private final CognitoUserService cognitoUserService;

    private final SsmClient ssmClient;

    private final StsClient stsClient;

    /**
     * Client for the AgentCore data plane. It is not a SigV4-signed SDK client: the
     * sub-agent runtimes are fronted by a JWT authorizer, and the caller's own bearer token is
     * forwarded so the sub-agent acts as the customer rather than as the supervisor.
     */
    private final RestClient restClient;

    /** Region hosting the sub-agents, from the AWS_REGION environment variable. */
    private final String region;

    private final String agentCoreEndpoint;

    /**
     * Runtime ids read from Parameter Store on first use, keyed by parameter name. The
     * parameters are written once per deployment, so re-reading them on every tool call would
     * only add latency; two threads racing here both read the same value.
     */
    private final Map<String, String> runtimeIds = new ConcurrentHashMap<>();

    /**
     * Account id read from STS on first use, cached for the same reason as the runtime ids:
     * the agent's identity does not change while it is running.
     */
    private volatile String accountId;

    public SubAgentToolSupport(@Value("${AWS_REGION:eu-west-1}") String region,
            final CognitoUserService cognitoUserService, final SsmClient ssmClient,
            final StsClient stsClient, final RestClient.Builder restClientBuilder) {
        this.region = region;
        this.cognitoUserService = cognitoUserService;
        this.ssmClient = ssmClient;
        this.stsClient = stsClient;
        this.agentCoreEndpoint = String.format("https://bedrock-agentcore.%s.amazonaws.com", region);
        this.restClient = restClientBuilder
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(HttpClientSettings.defaults().withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)))
                .build();
    }

    /** @return the region the sub-agent runtimes are invoked in */
    String region() {
        return region;
    }

    /**
     * Resolves the customer the bearer token was issued to.
     * <p>
     * The tools identify the customer this way rather than taking them as an argument:
     * anything a tool declares as a parameter becomes part of the JSON schema handed to the
     * model, which would leave the model free to invent a customer id.
     * @param token the caller's bearer token
     * @return the customer id on the token, or empty when the token resolves to no customer
     * or to one carrying no customer id
     */
    Optional<String> resolveCustomerId(String token) {
        return cognitoUserService.resolveUser(token).map(CognitoUser::customerId).filter(id -> !id.isBlank());
    }

    /**
     * Reads a sub-agent's runtime id from Parameter Store, caching it for subsequent calls.
     * @param parameterName the parameter the CDK stack publishes the runtime id to
     * @return the runtime id
     * @throws software.amazon.awssdk.services.ssm.model.SsmException when Parameter Store
     * rejects the read, including when the parameter does not exist
     */
    String resolveRuntimeId(String parameterName) {
        return runtimeIds.computeIfAbsent(parameterName, name -> {
            String value = ssmClient.getParameter(request -> request.name(name)).parameter().value();
            logger.info("Resolved runtime id {} from parameter {}", value, name);
            return value;
        });
    }

    /**
     * Invokes a sub-agent runtime as the customer whose token is supplied.
     * @param runtimeId the runtime to invoke
     * @param sessionId the session to invoke it under, already namespaced to the sub-agent
     * @param token the caller's bearer token, forwarded as the Authorization header
     * @param body the payload the sub-agent's entrypoint reads
     * @return the sub-agent's response body
     * @throws RestClientException when the runtime cannot be reached or answers with an
     * error status
     * @throws software.amazon.awssdk.services.sts.model.StsException when the account id
     * behind the agent's credentials cannot be resolved
     */
    String invokeRuntime(String runtimeId, String sessionId, String token, Object body) {
        var runtimeArn = String.format("arn:aws:bedrock-agentcore:%s:%s:runtime/%s", region, resolveAccountId(),
                runtimeId);
        var escapedArn = UriUtils.encode(runtimeArn, StandardCharsets.UTF_8);
        var url = String.format("%s/runtimes/%s/invocations?qualifier=DEFAULT", agentCoreEndpoint, escapedArn);

        logger.info("Calling runtime {} at {}/runtimes/{}", runtimeId, agentCoreEndpoint, escapedArn);

        return restClient.post()
                // The ARN is already percent-encoded, so the URI is passed pre-built to keep
                // the template expansion from encoding it a second time.
                .uri(URI.create(url))
                .header(AgentCoreHeaders.AUTHORIZATION, token)
                .header(AgentCoreHeaders.SESSION_ID, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);
    }

    /**
     * Reads the account the agent is running in from STS, caching it for subsequent calls.
     * <p>
     * The account cannot be taken from configuration the way the region is: the runtime ARNs
     * are built from whichever account the execution role belongs to, which is only known at
     * run time.
     * @return the account id behind the agent's credentials
     */
    private String resolveAccountId() {
        String cached = this.accountId;
        if (cached != null) {
            return cached;
        }
        String value = stsClient.getCallerIdentity().account();
        logger.info("Resolved account id {} from STS", value);
        this.accountId = value;
        return value;
    }

}
