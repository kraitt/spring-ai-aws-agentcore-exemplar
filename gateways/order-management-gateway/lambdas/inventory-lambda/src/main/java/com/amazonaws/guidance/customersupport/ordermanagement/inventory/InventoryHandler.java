package com.amazonaws.guidance.customersupport.ordermanagement.inventory;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lambda target behind the AgentCore Gateway inventory tools.
 *
 * <p>The gateway invokes this function once per tool call, passing the tool arguments as the
 * event payload and the tool name in the client context under
 * {@code bedrockAgentCoreToolName} (prefixed with the target name, e.g.
 * {@code inventory___get_inventory}).
 */
public class InventoryHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  static final String SUMMARY_TOOL = "get_inventory_summary";
  private static final String TOOL_NAME_KEY = "bedrockAgentCoreToolName";
  private static final String TOOL_NAME_SEPARATOR = "___";
  private static final String SUMMARY_PATH = "/inventory/summary";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Override
  public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
    try {
      log(context, "Event: " + MAPPER.writeValueAsString(event));

      List<?> data = isSummaryRequest(event, context)
          ? InventoryRepository.summary()
          : InventoryRepository.query(InventoryFilters.fromParameters(parameters(event)));

      Map<String, Object> body = new LinkedHashMap<>();
      body.put("data", data);
      body.put("count", data.size());
      return response(200, body);
    } catch (Exception e) {
      log(context, "Error: " + e);
      return response(500, Map.of("error", String.valueOf(e.getMessage())));
    }
  }

  /**
   * Tool arguments sit at the root of the event. Query string parameters are merged in for
   * callers that invoke this function through an API Gateway style payload.
   */
  private static Map<String, Object> parameters(Map<String, Object> event) {
    Map<String, Object> parameters = new HashMap<>(event);
    if (event.get("queryStringParameters") instanceof Map<?, ?> queryString) {
      queryString.forEach((key, value) -> parameters.put(String.valueOf(key), value));
    }
    return parameters;
  }

  private static boolean isSummaryRequest(Map<String, Object> event, Context context) {
    String toolName = toolName(context);
    if (toolName != null) {
      return SUMMARY_TOOL.equals(toolName);
    }
    return SUMMARY_PATH.equals(event.get("path"));
  }

  /** Returns the invoked tool name without its gateway target prefix, or null if absent. */
  static String toolName(Context context) {
    ClientContext clientContext = context == null ? null : context.getClientContext();
    Map<String, String> custom = clientContext == null ? null : clientContext.getCustom();
    String toolName = custom == null ? null : custom.get(TOOL_NAME_KEY);
    if (toolName == null || toolName.isBlank()) {
      return null;
    }
    int separator = toolName.lastIndexOf(TOOL_NAME_SEPARATOR);
    return separator < 0 ? toolName : toolName.substring(separator + TOOL_NAME_SEPARATOR.length());
  }

  private static Map<String, Object> response(int statusCode, Map<String, Object> body) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("statusCode", statusCode);
    response.put("headers", Map.of(
        "Content-Type", "application/json",
        "Access-Control-Allow-Origin", "*"));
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
