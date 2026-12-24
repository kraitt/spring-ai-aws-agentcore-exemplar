package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fronts the product recommendation sub-agent, which answers on top of a catalog lookup. */
@Component
public class ProductRecommendationTool extends SubAgentTool {

    public ProductRecommendationTool(
            @Value("${PRODUCT_RECOMMENDATION_AGENT_RUNTIME_ID_PARAM:}") String runtimeIdParameterName,
            final SubAgentToolSupport support) {
        super(support, new Descriptor("product recommendation", "Unable to retrieve product recommendations: ",
                "-product", "PRODUCT_RECOMMENDATION_AGENT_RUNTIME_ID_PARAM", runtimeIdParameterName));
    }

    @Tool(name = "findProductRecommendations", description = """
    Get product suggestions from catalog with pricing, ratings, and availability. Include customer preferences in query for personalized recommendations using the Product Recommendation specialist Agent.

    Args:
        query: The product recommendation query (include customer preferences, categories, or price range for better results)

    Returns:
        Response from the product recommendation agent or structured error message
    """)
    public String findProductRecommendations(String query, ToolContext toolContext) {
        return invoke(query, toolContext);
    }

}
