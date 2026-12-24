package com.amazonaws.guidance.customersupport.personalization.customerdatabase;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Lambda target behind the AgentCore Gateway customer database tools.
 *
 * <p>The gateway invokes this function once per tool call, passing the tool arguments as the
 * event payload and the tool name in the client context under
 * {@code bedrockAgentCoreToolName} (prefixed with the target name, e.g.
 * {@code customer-database___get_profile}).
 */
public class CustomerDatabaseHandler
    implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  static final String PROFILE_TOOL = "get_profile";
  static final String SIMILAR_INSIGHTS_TOOL = "get_similar_insights";

  private static final String TOOL_NAME_KEY = "bedrockAgentCoreToolName";
  private static final String TOOL_NAME_SEPARATOR = "___";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Override
  public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
    try {
      String fullToolName = fullToolName(context);
      if (fullToolName == null) {
        return response(400, "error", "No tool name provided in context");
      }

      String customerId = customerId(event);
      if (customerId == null) {
        return response(400, "error", "customer_id is required");
      }

      String toolName = stripTargetPrefix(fullToolName);
      return switch (toolName) {
        case PROFILE_TOOL -> response(200, "result", profile(customerId));
        case SIMILAR_INSIGHTS_TOOL -> response(200, "result", similarInsights(customerId));
        default -> response(400, "error",
            "Unknown tool: " + toolName + " (full: " + fullToolName + ")");
      };
    } catch (Exception e) {
      return response(500, "error", String.valueOf(e.getMessage()));
    }
  }

  private static String profile(String customerId) {
    return CustomerRepository.findById(customerId)
        .map(CustomerProfileReport::render)
        .orElseGet(() -> notFound(customerId));
  }

  private static String similarInsights(String customerId) {
    Optional<CustomerProfile> target = CustomerRepository.findById(customerId);
    if (target.isEmpty()) {
      return notFound(customerId);
    }
    return SimilarCustomerReport.render(
        customerId, target.get(), CustomerRepository.findSimilar(target.get()));
  }

  private static String notFound(String customerId) {
    return "Customer " + customerId + " not found";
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

  private static String customerId(Map<String, Object> event) {
    Object value = event.get("customer_id");
    if (value == null) {
      return null;
    }
    String customerId = value.toString().trim();
    return customerId.isEmpty() ? null : customerId;
  }

  private static Map<String, Object> response(int statusCode, String bodyKey, String bodyValue) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("statusCode", statusCode);
    response.put("body", stringify(Map.of(bodyKey, bodyValue)));
    return response;
  }

  private static String stringify(Map<String, Object> body) {
    try {
      return MAPPER.writeValueAsString(body);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Unable to serialize response body", e);
    }
  }
}
