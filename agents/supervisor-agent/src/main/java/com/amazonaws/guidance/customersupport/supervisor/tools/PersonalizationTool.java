package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fronts the personalization sub-agent, which answers on top of a memory lookup. */
@Component
public class PersonalizationTool extends SubAgentTool {

    public PersonalizationTool(
            @Value("${PERSONALIZATION_AGENT_RUNTIME_ID_PARAM:}") String runtimeIdParameterName,
            final SubAgentToolSupport support) {
        super(support, new Descriptor("personalization", "Unable to retrieve personalized recommendations: ",
                "-personalization", "PERSONALIZATION_AGENT_RUNTIME_ID_PARAM", runtimeIdParameterName));
    }

    @Tool(name = "findCustomerPreferences", description = """
    Get customer preferences, browsing history, and behavioral insights to inform personalized experiences using the Personalization Specialist Agent.

    Args:
        query: The personalization query to send to the agent

    Returns:
        Response from the personalization agent or structured error message
    """)
    public String findCustomerPreferences(String query, ToolContext toolContext) {
        return invoke(query, toolContext);
    }

}
