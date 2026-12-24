package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lambda target behind the AgentCore Gateway sponsored product tools.
 *
 * <p>The gateway invokes this function once per tool call, passing the tool arguments as the
 * event payload and the tool name in the client context under
 * {@code bedrockAgentCoreToolName} (prefixed with the target name, e.g.
 * {@code sponsored-products___get_sponsored_by_tier}).
 */
public class SponsoredProductsHandler
    implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  static final String TOP_RATED_TOOL = "get_top_rated_sponsored";
  static final String HIGHEST_PRIORITY_TOOL = "get_highest_priority_sponsored";
  static final String BY_TIER_TOOL = "get_sponsored_by_tier";

  private static final String TOOL_NAME_KEY = "bedrockAgentCoreToolName";
  private static final String TOOL_NAME_SEPARATOR = "___";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Override
  public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
    try {
      String fullToolName = fullToolName(context);
      if (fullToolName == null) {
        return response(400, Map.of("error", "No tool name provided in context"));
      }

      SponsoredProductFilters filters = SponsoredProductFilters.fromParameters(event);
      String toolName = stripTargetPrefix(fullToolName);

      if (BY_TIER_TOOL.equals(toolName) && filters.sponsorTier() == null) {
        return response(400, Map.of(
            "error", "sponsor_tier parameter is required for " + BY_TIER_TOOL));
      }

      List<SponsoredProduct> data = switch (toolName) {
        case TOP_RATED_TOOL -> SponsoredProductRepository.topRated(filters);
        case HIGHEST_PRIORITY_TOOL -> SponsoredProductRepository.highestPriority(filters);
        case BY_TIER_TOOL -> SponsoredProductRepository.byTier(filters);
        default -> null;
      };

      if (data == null) {
        return response(400, Map.of("error", "Invalid tool name: " + fullToolName));
      }

      Map<String, Object> body = new LinkedHashMap<>();
      body.put("data", data);
      body.put("count", data.size());
      return response(200, body);
    } catch (Exception e) {
      log(context, "Unexpected error: " + e);
      return response(500, Map.of("error", "Unexpected error: " + e.getMessage()));
    }
  }

  /** Returns the invoked tool name including its gateway target prefix, or null if absent. */
  private static String fullToolName(Context context) {
    ClientContext clientContext = context == null ? null : context.getClientContext();
    Map<String, String> custom = clientContext == null ? null : clientContext.getCustom();
    String toolName = custom == null ? null : custom.get(TOOL_NAME_KEY);
    return toolName == null || toolName.isBlank() ? null : toolName;
  }

  private static String stripTargetPrefix(String fullToolName) {
    int separator = fullToolName.lastIndexOf(TOOL_NAME_SEPARATOR);
    return separator < 0
        ? fullToolName
        : fullToolName.substring(separator + TOOL_NAME_SEPARATOR.length());
  }

  private static Map<String, Object> response(int statusCode, Map<String, Object> body) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("statusCode", statusCode);
    response.put("body", stringify(body));
    return response;
  }

  private static String stringify(Map<String, Object> body) {
    try {
      return MAPPER.writeValueAsString(body);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Unable to serialize response body", e);
    }
  }

  private static void log(Context context, String message) {
    if (context != null && context.getLogger() != null) {
      context.getLogger().log(message);
    }
  }
}
