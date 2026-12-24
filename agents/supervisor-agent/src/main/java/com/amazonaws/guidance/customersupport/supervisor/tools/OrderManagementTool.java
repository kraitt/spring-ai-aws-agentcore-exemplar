package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fronts the order management sub-agent, which answers behind an MCP gateway. */
@Component
public class OrderManagementTool extends SubAgentTool {

    public OrderManagementTool(
            @Value("${ORDER_MANAGEMENT_AGENT_RUNTIME_ID_PARAM:}") String runtimeIdParameterName,
            final SubAgentToolSupport support) {
        super(support, new Descriptor("order management", "Unable to retrieve order information: ", "-order",
                "ORDER_MANAGEMENT_AGENT_RUNTIME_ID_PARAM", runtimeIdParameterName));
    }

    @Tool(name = "findOrderDetails", description = """
    Query order status, shipping tracking, return status, and inventory availability using the Order Management specialist Agent.

    Args:
        query: The order-related query to send to the agent

    Returns:
        Response from the order management agent or structured error message
    """)
    public String findOrderDetails(String query, ToolContext toolContext) {
        return invoke(query, toolContext);
    }

}
