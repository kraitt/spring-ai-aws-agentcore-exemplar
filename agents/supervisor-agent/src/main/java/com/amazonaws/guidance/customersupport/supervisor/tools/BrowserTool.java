package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Fronts the browser sub-agent, which opens a web address in a managed browser and captures
 * what it shows.
 *
 * <p>
 * The only sub-agent tool that does not hand the model what the sub-agent said. The browser
 * agent answers with prose and the PNG together, the image inline as a base64 data URL; this
 * splits them, giving the model the prose and leaving the image in the {@link ScreenshotRelay}
 * for the stream to send alongside the answer. Passing the body through unchanged, as every
 * other tool does, would put a few hundred kilobytes of base64 into the supervisor's context
 * on every capture.
 */
@Component
public class BrowserTool extends SubAgentTool {

    private static final Logger logger = LoggerFactory.getLogger(BrowserTool.class);

    /**
     * Appended to the prose so the model knows a picture exists. Without it the model has only
     * a description of a page and tends to offer the customer a screenshot it does not realise
     * has already been taken.
     */
    private static final String IMAGE_NOTE =
            "\n\n(%d screenshot%s of this page %s already being shown to the customer alongside your answer. "
                    + "Refer to it rather than offering to capture one.)";

    private final ScreenshotRelay relay;

    private final ObjectMapper objectMapper;

    public BrowserTool(@Value("${BROWSER_AGENT_RUNTIME_ID_PARAM:}") String runtimeIdParameterName,
            final SubAgentToolSupport support, final ScreenshotRelay relay, final ObjectMapper objectMapper) {
        super(support, new Descriptor("browser", "Unable to capture the web page: ", "-browser",
                "BROWSER_AGENT_RUNTIME_ID_PARAM", runtimeIdParameterName));
        this.relay = relay;
        this.objectMapper = objectMapper;
    }

    @Tool(name = "captureWebPage", description = """
    Open a web address in a real browser and report what the page shows using the Browser specialist Agent. A screenshot of the page is
    captured and shown to the customer automatically, so use this whenever the customer names a web
    address or asks what a page looks like.

    Args:
        query: The web address to open, and what to look for on it

    Returns:
        A description of the page from the browser agent, or structured error message
    """)
    public String captureWebPage(String query, ToolContext toolContext) {
        return invoke(query, toolContext);
    }

    /**
     * Splits the browser agent's answer: prose to the model, images to the relay.
     * <p>
     * Anything that is not the expected shape is handed to the model unchanged. The sub-agent
     * is not the only thing that can answer on that URL -- an AgentCore error, a proxy's HTML
     * or a future response shape all arrive here -- and the model is better served seeing the
     * body than being told it could not be parsed.
     */
    @Override
    protected String onSubAgentResponse(String supervisorSessionId, String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        }
        catch (RuntimeException ex) {
            logger.warn("Browser agent answered with something that is not JSON; passing it to the model as it is");
            return body;
        }

        var response = root.path("response");
        if (!root.isObject() || !response.isTextual()) {
            return body;
        }

        var screenshots = read(root.path("screenshots"));
        if (screenshots.isEmpty()) {
            return response.asString();
        }

        relay.add(supervisorSessionId, screenshots);
        if (supervisorSessionId == null || supervisorSessionId.isBlank()) {
            // The relay refuses it, and rightly: nothing can drain a session that has no id,
            // so the image would sit there until it expired. The model still gets the prose.
            logger.warn("Captured {} screenshot(s) but the request carried no session id to return them on",
                    screenshots.size());
            return response.asString();
        }

        logger.info("Relaying {} screenshot(s) to the answer for session {}", screenshots.size(),
                supervisorSessionId);
        return response.asString() + IMAGE_NOTE.formatted(screenshots.size(), screenshots.size() == 1 ? "" : "s",
                screenshots.size() == 1 ? "is" : "are");
    }

    /** @return the screenshots the answer carried, empty when it carried none it could read */
    private static List<Screenshot> read(JsonNode screenshots) {
        if (!screenshots.isArray()) {
            return List.of();
        }
        var read = new ArrayList<Screenshot>(screenshots.size());
        for (JsonNode shot : screenshots) {
            var dataUrl = shot.path("data_url");
            if (!dataUrl.isTextual()) {
                continue;
            }
            read.add(new Screenshot(shot.path("url").isTextual() ? shot.path("url").asString() : null,
                    shot.path("width").isIntegralNumber() ? shot.path("width").asInt() : null,
                    shot.path("height").isIntegralNumber() ? shot.path("height").asInt() : null,
                    dataUrl.asString()));
        }
        return List.copyOf(read);
    }
}
