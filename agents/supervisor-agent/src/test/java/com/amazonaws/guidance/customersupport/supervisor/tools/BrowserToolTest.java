package com.amazonaws.guidance.customersupport.supervisor.tools;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeCognitoIdentityProviderClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeSsmClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.FakeStsClient;
import com.amazonaws.guidance.customersupport.supervisor.testsupport.RecordingInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The one sub-agent tool that does not hand the model what the sub-agent said.
 *
 * <p>
 * The browser agent answers with prose <em>and</em> the PNG it captured, inline as a base64
 * data URL. Passing that body through the way every other tool does would put a few hundred
 * kilobytes of base64 into the supervisor's context on every capture: it would cost real money
 * per turn, crowd out the conversation, and tell the model nothing it can act on. So the tool
 * splits the two — prose to the model, image to the relay the stream drains — and most of what
 * is asserted here is that split holding under bodies that are not the happy one.
 */
class BrowserToolTest {

    private static final String PARAMETER_NAME = "/agents/browser/runtime-id";

    private static final String SESSION_ID = "session-42";

    /** A whole PNG as far as anything here is concerned. */
    private static final String DATA_URL = "data:image/png;base64,iVBORw==";

    private static final String BODY_WITH_SCREENSHOT = """
            {"response":"PAGE: https://example.com\\nSUMMARY: a landing page.",
             "screenshots":[{"url":"https://example.com","width":1456,"height":819,
                             "data_url":"%s"}]}""".formatted(DATA_URL);

    private RecordingInterceptor interceptor;

    private SubAgentToolSupport support;

    private ScreenshotRelay relay;

    @BeforeEach
    void setUp() {
        var cognitoClient = new FakeCognitoIdentityProviderClient().answering("sub-1",
                AttributeType.builder().name("custom:customer_id").value("CUST-1").build());
        var ssmClient = new FakeSsmClient().withParameter(PARAMETER_NAME, "runtime-browser");
        interceptor = new RecordingInterceptor().responding(HttpStatus.OK, BODY_WITH_SCREENSHOT);
        support = new SubAgentToolSupport("eu-west-1", new CognitoUserService(cognitoClient), ssmClient,
                new FakeStsClient("123456789012"), RestClient.builder().requestInterceptor(interceptor));
        relay = new ScreenshotRelay();
    }

    private BrowserTool tool() {
        return new BrowserTool(PARAMETER_NAME, support, relay, new ObjectMapper());
    }

    private String capture() {
        return tool().captureWebPage("screenshot https://example.com", toolContext(SESSION_ID));
    }

    @Test
    void handsTheModelTheProseWithoutTheImage() {
        var answer = capture();

        assertThat(answer).startsWith("PAGE: https://example.com\nSUMMARY: a landing page.")
            .doesNotContain("base64")
            .doesNotContain("data:image")
            .doesNotContain("iVBORw");
    }

    @Test
    void relaysTheImageUnderTheSupervisorsOwnSession() {
        capture();

        // Not "session-42-browser". The sub-agent is invoked under a namespaced session so its
        // memory does not collide with the supervisor's, but the stream that will emit this
        // image only knows the session the customer's request arrived on.
        assertThat(relay.drain(SESSION_ID)).singleElement().satisfies(shot -> {
            assertThat(shot.url()).isEqualTo("https://example.com");
            assertThat(shot.width()).isEqualTo(1456);
            assertThat(shot.height()).isEqualTo(819);
            assertThat(shot.dataUrl()).isEqualTo(DATA_URL);
        });
    }

    @Test
    void stillInvokesTheSubAgentUnderItsOwnNamespacedSession() {
        capture();

        assertThat(interceptor.onlyRequest().headers().getFirst(AgentCoreHeaders.SESSION_ID))
            .isEqualTo(SESSION_ID + "-browser");
    }

    @Test
    void tellsTheModelTheImageIsOnItsWayToTheCustomer() {
        // Without this the model has no idea a picture was produced, and writes an answer that
        // offers to capture a screenshot that has in fact already been taken and sent.
        assertThat(capture()).contains("1 screenshot of this page is already being shown to the customer");
    }

    @Test
    void countsTheImagesCorrectlyWhenThereIsMoreThanOne() {
        interceptor.responding(HttpStatus.OK, """
                {"response":"Two pages.","screenshots":[
                  {"url":"https://example.com","width":1,"height":2,"data_url":"data:image/png;base64,a"},
                  {"url":"https://example.org","width":1,"height":2,"data_url":"data:image/png;base64,b"}]}""");

        assertThat(capture()).contains("2 screenshots of this page are already being shown to the customer");
        assertThat(relay.drain(SESSION_ID)).hasSize(2);
    }

    @Test
    void passesAnAnswerWithNoScreenshotStraightThrough() {
        interceptor.responding(HttpStatus.OK, """
                {"response":"I could not find a web address in that request.","screenshots":[]}""");

        assertThat(capture()).isEqualTo("I could not find a web address in that request.");
        assertThat(relay.drain(SESSION_ID)).isEmpty();
    }

    /**
     * The sub-agent is not the only thing that can answer on that URL. An AgentCore error, a
     * proxy's HTML, or a future response shape all arrive here as a body that is not the one
     * expected, and the model is better served by seeing it than by a parse failure.
     */
    @Test
    void handsAnUnrecognisedBodyToTheModelUnchanged() {
        interceptor.responding(HttpStatus.OK, "Service Unavailable");

        assertThat(capture()).isEqualTo("Service Unavailable");
        assertThat(relay.drain(SESSION_ID)).isEmpty();
    }

    @Test
    void handsJsonWithoutAResponseFieldToTheModelUnchanged() {
        interceptor.responding(HttpStatus.OK, "{\"unexpected\":true}");

        assertThat(capture()).isEqualTo("{\"unexpected\":true}");
    }

    /**
     * A screenshot the stream cannot be told about is worse than no screenshot: it would sit
     * in the relay until it expired and then surface on somebody else's turn.
     */
    @Test
    void keepsNoImageWhenTheRequestCarriedNoSession() {
        var answer = tool().captureWebPage("screenshot https://example.com", toolContext(null));

        assertThat(answer).isEqualTo("PAGE: https://example.com\nSUMMARY: a landing page.");
        assertThat(relay.isEmpty()).isTrue();
    }

    @Test
    void reportsAFailureWithTheBrowserPrefix() {
        interceptor.responding(HttpStatus.INTERNAL_SERVER_ERROR, "runtime exploded");

        assertThat(capture()).startsWith("Unable to capture the web page: ").contains("500");
    }

    private static ToolContext toolContext(String sessionId) {
        var headers = new HttpHeaders();
        headers.add(AgentCoreHeaders.AUTHORIZATION, "Bearer token-abc");
        if (sessionId != null) {
            headers.add(AgentCoreHeaders.SESSION_ID, sessionId);
        }
        return new ToolContext(AgentCoreToolContext.of(new AgentCoreContext(headers)));
    }
}
