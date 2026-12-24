package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fronts the troubleshooting sub-agent, which answers on top of a knowledge base retrieval. */
@Component
public class TroubleshootingTool extends SubAgentTool {

    public TroubleshootingTool(
            @Value("${TROUBLESHOOTING_AGENT_RUNTIME_ID_PARAM:}") String runtimeIdParameterName,
            final SubAgentToolSupport support) {
        super(support, new Descriptor("troubleshooting", "Unable to retrieve troubleshooting guidance: ",
                "-troubleshoot", "TROUBLESHOOTING_AGENT_RUNTIME_ID_PARAM", runtimeIdParameterName));
    }

    @Tool(name = "findTroubleshootingGuidance", description = """
    Query technical documentation, troubleshooting guides, FAQs, and warranty information using the Troubleshooting specialist Agent.

    Args:
        query: The troubleshooting query to send to the agent

    Returns:
        Response from the troubleshooting agent or structured error message
    """)
    public String findTroubleshootingGuidance(String query, ToolContext toolContext) {
        return invoke(query, toolContext);
    }

}
