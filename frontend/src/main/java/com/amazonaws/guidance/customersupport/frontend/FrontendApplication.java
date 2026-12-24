package com.amazonaws.guidance.customersupport.frontend;

import com.amazonaws.guidance.customersupport.frontend.config.FrontendProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Serves the customer support chat client and brokers its calls to the supervisor agent.
 *
 * <p>
 * The application exists because a browser cannot invoke the AgentCore runtime itself. The
 * invocation carries {@code X-Amzn-Bedrock-AgentCore-Runtime-Session-Id}, which is not a
 * CORS-safelisted request header, so the browser sends a preflight first -- and
 * {@code bedrock-agentcore.{region}.amazonaws.com} is a data plane endpoint built for SDK
 * callers that does not answer one. The request never leaves the page. Something same-origin
 * has to make the call instead.
 *
 * <p>
 * That is the whole of its purpose. It holds no AWS credentials and grants no authority the
 * customer does not already have: every call to the runtime carries the customer's own Cognito
 * access token. Keeping those tokens out of page JavaScript is a consequence of the design
 * rather than its motive, and a welcome one.
 */
@SpringBootApplication
@EnableConfigurationProperties(FrontendProperties.class)
public class FrontendApplication {

    public static void main(String[] args) {
        SpringApplication.run(FrontendApplication.class, args);
    }

}
