package com.amazonaws.guidance.customersupport.supervisor.tools;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeCognitoIdentityProviderClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeSsmClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeStsClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingInterceptor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks what each of the four tools contributes on top of {@link SubAgentTool}: the failure
 * prefix the model sees, the session namespace, the environment variable named when the
 * runtime id is missing, and the tool name the model calls it by.
 */
class SubAgentToolDescriptorTest {

    private static final String PARAMETER_NAME = "/agents/runtime-id";

    /**
     * One tool under test. {@code build} and {@code invoke} are supplied per tool because
     * each subclass declares its own {@code @Tool} method — Spring AI derives one tool
     * definition per annotated method, so they cannot share an inherited one.
     */
    private record ToolCase(String name, BiFunction<String, SubAgentToolSupport, SubAgentTool> build,
            BiFunction<SubAgentTool, ToolContext, String> invoke, String failurePrefix, String sessionSuffix,
            String environmentVariable, String toolName) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Stream<ToolCase> tools() {
        return Stream.of(
                new ToolCase("order management", OrderManagementTool::new,
                        (tool, context) -> ((OrderManagementTool) tool).findOrderDetails("a query", context),
                        "Unable to retrieve order information: ", "-order",
                        "ORDER_MANAGEMENT_AGENT_RUNTIME_ID_PARAM", "findOrderDetails"),
                new ToolCase("personalization", PersonalizationTool::new,
                        (tool, context) -> ((PersonalizationTool) tool).findCustomerPreferences("a query", context),
                        "Unable to retrieve personalized recommendations: ", "-personalization",
                        "PERSONALIZATION_AGENT_RUNTIME_ID_PARAM", "findCustomerPreferences"),
                new ToolCase("product recommendation", ProductRecommendationTool::new,
                        (tool, context) -> ((ProductRecommendationTool) tool).findProductRecommendations("a query",
                                context),
                        "Unable to retrieve product recommendations: ", "-product",
                        "PRODUCT_RECOMMENDATION_AGENT_RUNTIME_ID_PARAM", "findProductRecommendations"),
                new ToolCase("troubleshooting", TroubleshootingTool::new,
                        (tool, context) -> ((TroubleshootingTool) tool).findTroubleshootingGuidance("a query",
                                context),
                        "Unable to retrieve troubleshooting guidance: ", "-troubleshoot",
                        "TROUBLESHOOTING_AGENT_RUNTIME_ID_PARAM", "findTroubleshootingGuidance"));
    }

    private static ToolContext toolContext() {
        var headers = new HttpHeaders();
        headers.add(AgentCoreHeaders.AUTHORIZATION, "Bearer token");
        headers.add(AgentCoreHeaders.SESSION_ID, "session-1");
        return new ToolContext(AgentCoreToolContext.of(new AgentCoreContext(headers)));
    }

    private static SubAgentToolSupport support(RecordingInterceptor interceptor) {
        var cognitoClient = new FakeCognitoIdentityProviderClient().answering("sub-1",
                AttributeType.builder().name("custom:customer_id").value("CUST-1").build());
        return new SubAgentToolSupport("eu-west-1", new CognitoUserService(cognitoClient),
                new FakeSsmClient().withParameter(PARAMETER_NAME, "runtime-abc"), new FakeStsClient("123456789012"),
                RestClient.builder().requestInterceptor(interceptor));
    }

    @ParameterizedTest
    @MethodSource("tools")
    void prefixesItsFailuresSoTheModelSeesOneRecognisableShape(ToolCase toolCase) {
        var tool = toolCase.build().apply(PARAMETER_NAME, support(new RecordingInterceptor()));

        assertThat(toolCase.invoke().apply(tool, new ToolContext(java.util.Map.of())))
                .isEqualTo(toolCase.failurePrefix() + "Request context not available");
    }

    @ParameterizedTest
    @MethodSource("tools")
    void namesItsOwnEnvironmentVariableWhenTheRuntimeIdParameterIsMissing(ToolCase toolCase) {
        var tool = toolCase.build().apply("", support(new RecordingInterceptor()));

        assertThat(toolCase.invoke().apply(tool, toolContext()))
                .isEqualTo(toolCase.failurePrefix() + toolCase.environmentVariable() + " environment variable not set");
    }

    @ParameterizedTest
    @MethodSource("tools")
    void invokesItsSubAgentUnderItsOwnSessionNamespace(ToolCase toolCase) {
        var interceptor = new RecordingInterceptor().responding(HttpStatus.OK, "an answer");
        var tool = toolCase.build().apply(PARAMETER_NAME, support(interceptor));

        assertThat(toolCase.invoke().apply(tool, toolContext())).isEqualTo("an answer");
        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.SESSION_ID))
                .isEqualTo("session-1" + toolCase.sessionSuffix());
    }

    @ParameterizedTest
    @MethodSource("tools")
    void exposesExactlyOneToolToTheModelUnderTheExpectedName(ToolCase toolCase) {
        var tool = toolCase.build().apply(PARAMETER_NAME, support(new RecordingInterceptor()));

        var annotated = Arrays.stream(tool.getClass().getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Tool.class))
                .toList();

        assertThat(annotated).singleElement()
                .satisfies(method -> {
                    assertThat(method.getAnnotation(Tool.class).name()).isEqualTo(toolCase.toolName());
                    assertThat(method.getAnnotation(Tool.class).description()).isNotBlank();
                });
    }

    @Test
    void givesEachSubAgentADistinctSessionNamespaceAndFailurePrefix() {
        var cases = tools().toList();

        assertThat(cases).extracting(ToolCase::sessionSuffix).doesNotHaveDuplicates();
        assertThat(cases).extracting(ToolCase::failurePrefix).doesNotHaveDuplicates();
        assertThat(cases).extracting(ToolCase::toolName).doesNotHaveDuplicates();
    }

    @Test
    void keepsTheToolNamesTheSystemPromptAdvertises() {
        assertThat(tools().map(ToolCase::toolName).toList()).containsExactlyInAnyOrderElementsOf(
                List.of("findOrderDetails", "findCustomerPreferences", "findProductRecommendations",
                        "findTroubleshootingGuidance"));
    }

}
