package com.amazonaws.guidance.customersupport.personalization.browsingkb;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lambda target behind the AgentCore Gateway browsing knowledge base tool.
 *
 * <p>The gateway invokes this function once per tool call, passing the tool arguments as the
 * event payload and the tool name in the client context under
 * {@code bedrockAgentCoreToolName} (prefixed with the target name, e.g.
 * {@code browsing-kb___get_browsing_behavior}).
 */
public class BrowsingKbHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  static final String BROWSING_BEHAVIOR_TOOL = "get_browsing_behavior";
  static final int DEFAULT_LIMIT = 5;

  private static final String TOOL_NAME_KEY = "bedrockAgentCoreToolName";
  private static final String TOOL_NAME_SEPARATOR = "___";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final BrowsingKnowledgeBase knowledgeBase;

  /** Used by the Lambda runtime, which requires a no-argument constructor. */
  public BrowsingKbHandler() {
    this(BedrockBrowsingKnowledgeBase.fromEnvironment());
  }

  BrowsingKbHandler(BrowsingKnowledgeBase knowledgeBase) {
    this.knowledgeBase = knowledgeBase;
  }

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
      if (!BROWSING_BEHAVIOR_TOOL.equals(toolName)) {
        return response(400, "error",
            "Unknown tool: " + toolName + " (full: " + fullToolName + ")");
      }

      return response(200, "result", BrowsingBehaviorReport.render(
          customerId, knowledgeBase.sessions(customerId, limit(event))));
    } catch (Exception e) {
      return response(500, "error", String.valueOf(e.getMessage()));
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

  private static String customerId(Map<String, Object> event) {
    Object value = event.get("customer_id");
    if (value == null) {
      return null;
    }
    String customerId = value.toString().trim();
    return customerId.isEmpty() ? null : customerId;
  }

  /** The tool schema declares an integer, but string arguments are tolerated. */
  private static int limit(Map<String, Object> event) {
    Object value = event.get("limit");
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value == null || value.toString().isBlank()) {
      return DEFAULT_LIMIT;
    }
    return Integer.parseInt(value.toString().trim());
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
