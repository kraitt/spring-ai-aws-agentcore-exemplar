package com.amazonaws.guidance.customersupport.troubleshooting.kbquery;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lambda target behind the AgentCore Gateway knowledge base tools of the Troubleshooting Agent.
 *
 * <p>The gateway invokes this function once per tool call, passing the tool arguments as the
 * event payload and the tool name in the client context under {@code bedrockAgentCoreToolName}
 * (prefixed with the target name, e.g. {@code kb-query___search_troubleshooting}).
 */
public class KbQueryHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  static final String QUERY_KNOWLEDGE_BASE_TOOL = "query_knowledge_base";
  static final String SEARCH_TROUBLESHOOTING_TOOL = "search_troubleshooting";
  static final String GET_FAQ_TOOL = "get_faq";

  static final int DEFAULT_MAX_RESULTS = 5;
  /** A guided search only needs the top few solutions to read as a coherent guide. */
  static final int TROUBLESHOOTING_MAX_RESULTS = 3;
  static final int FAQ_MAX_RESULTS = 5;

  private static final String TOOL_NAME_KEY = "bedrockAgentCoreToolName";
  private static final String TOOL_NAME_SEPARATOR = "___";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final TroubleshootingKnowledgeBase knowledgeBase;

  /** Used by the Lambda runtime, which requires a no-argument constructor. */
  public KbQueryHandler() {
    this(BedrockTroubleshootingKnowledgeBase.fromEnvironment());
  }

  KbQueryHandler(TroubleshootingKnowledgeBase knowledgeBase) {
    this.knowledgeBase = knowledgeBase;
  }

  @Override
  public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
    try {
      String fullToolName = fullToolName(context);
      if (fullToolName == null) {
        return response(400, "error", "No tool name provided in context");
      }

      String toolName = stripTargetPrefix(fullToolName);
      return switch (toolName) {
        case QUERY_KNOWLEDGE_BASE_TOOL -> queryKnowledgeBase(event);
        case SEARCH_TROUBLESHOOTING_TOOL -> searchTroubleshooting(event);
        case GET_FAQ_TOOL -> getFaq(event);
        default -> response(400, "error",
            "Unknown tool: " + toolName + " (full: " + fullToolName + ")");
      };
    } catch (Exception e) {
      return response(500, "error", String.valueOf(e.getMessage()));
    }
  }

  /** Returns raw chunks with their scores and metadata for the agent to interpret itself. */
  private Map<String, Object> queryKnowledgeBase(Map<String, Object> event) {
    String query = string(event, "query");
    if (query == null) {
      return response(400, "error", "query parameter is required");
    }

    List<Map<String, Object>> results =
        knowledgeBase.query(query, maxResults(event)).stream()
            .map(KnowledgeBaseResult::asToolResult)
            .toList();

    return response(200, "result", results);
  }

  private Map<String, Object> searchTroubleshooting(Map<String, Object> event) {
    String productName = string(event, "product_name");
    String issueType = string(event, "issue_type");
    if (productName == null || issueType == null) {
      return response(400, "error", "product_name and issue_type are required");
    }

    try {
      return response(200, "result", TroubleshootingReport.troubleshootingGuide(
          productName,
          issueType,
          knowledgeBase.query(
              productName + " " + issueType + " troubleshooting", TROUBLESHOOTING_MAX_RESULTS)));
    } catch (RuntimeException e) {
      // The guided tools answer in prose, so a retrieval failure is reported to the agent as part
      // of the answer rather than as a tool error that would abort the conversation.
      return response(200, "result",
          "Error searching troubleshooting information: " + e.getMessage());
    }
  }

  private Map<String, Object> getFaq(Map<String, Object> event) {
    String productName = string(event, "product_name");
    if (productName == null) {
      return response(400, "error", "product_name is required");
    }

    try {
      return response(200, "result", TroubleshootingReport.faq(
          productName,
          knowledgeBase.query(
              productName + " FAQ frequently asked questions", FAQ_MAX_RESULTS)));
    } catch (RuntimeException e) {
      return response(200, "result", "Error retrieving FAQ information: " + e.getMessage());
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

  private static String string(Map<String, Object> event, String key) {
    Object value = event.get(key);
    if (value == null) {
      return null;
    }
    String text = value.toString().trim();
    return text.isEmpty() ? null : text;
  }

  /** The tool schema declares an integer, but string arguments are tolerated. */
  private static int maxResults(Map<String, Object> event) {
    Object value = event.get("max_results");
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value == null || value.toString().isBlank()) {
      return DEFAULT_MAX_RESULTS;
    }
    return Integer.parseInt(value.toString().trim());
  }

  private static Map<String, Object> response(int statusCode, String bodyKey, Object bodyValue) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("statusCode", statusCode);
    response.put("body", stringify(bodyKey, bodyValue));
    return response;
  }

  private static String stringify(String bodyKey, Object bodyValue) {
    try {
      Map<String, Object> body = new LinkedHashMap<>();
      body.put(bodyKey, bodyValue);
      return MAPPER.writeValueAsString(body);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Unable to serialize response body", e);
    }
  }
}
