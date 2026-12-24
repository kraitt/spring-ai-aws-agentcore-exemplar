package com.amazonaws.guidance.customersupport.frontend;

import com.amazonaws.guidance.customersupport.frontend.auth.AuthController;
import com.amazonaws.guidance.customersupport.frontend.auth.CognitoSignIn;
import com.amazonaws.guidance.customersupport.frontend.auth.CustomerDirectory;
import com.amazonaws.guidance.customersupport.frontend.chat.AgentInvocation;
import com.amazonaws.guidance.customersupport.frontend.chat.ChatController;
import com.amazonaws.guidance.customersupport.frontend.config.DeploymentOutputs;
import com.amazonaws.guidance.customersupport.frontend.memory.MemoryController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the application for real.
 *
 * <p>
 * This exists because of a failure the rest of the suite cannot see. Every other test builds
 * its collaborators with {@code new}, so a bean that Spring cannot construct -- one with two
 * candidate constructors, say, or one asking for a type Boot no longer autoconfigures -- passes
 * all of them and then fails on startup. Only loading the context catches that, and the cost is
 * one test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "frontend.deployment-outputs=src/test/resources/test-deployment-outputs.json")
class FrontendApplicationTest {

    @Autowired
    private DeploymentOutputs outputs;

    @Autowired
    private CognitoSignIn signIn;

    @Autowired
    private AgentInvocation invocation;

    @Autowired
    private AuthController authController;

    @Autowired
    private ChatController chatController;

    @Autowired
    private CustomerDirectory customers;

    @Autowired
    private MemoryController memoryController;

    @Test
    void buildsEveryBeanTheApplicationNeeds() {
        assertThat(signIn).isNotNull();
        assertThat(invocation).isNotNull();
        assertThat(authController).isNotNull();
        assertThat(chatController).isNotNull();
        assertThat(customers).isNotNull();
        assertThat(memoryController).isNotNull();
    }

    @Test
    void readsTheDeploymentOutputsTheConfigurationPointedAt() {
        assertThat(outputs.region()).isEqualTo("eu-west-1");
        assertThat(outputs.userPoolClientId()).isEqualTo("test-client-id");
        assertThat(outputs.supervisorRuntimeArn()).endsWith("runtime/supervisor-test");
    }

}
