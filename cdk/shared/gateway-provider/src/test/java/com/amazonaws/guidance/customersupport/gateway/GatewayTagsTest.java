package com.amazonaws.guidance.customersupport.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayTargetRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayTargetResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreatePolicyEngineRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreatePolicyEngineResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreatePolicyRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreatePolicyResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GatewayStatus;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetGatewayRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetGatewayResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetPolicyEngineRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetPolicyEngineResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetPolicyRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetPolicyResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListGatewayTargetsRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListGatewayTargetsResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListPoliciesRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListPoliciesResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListPolicyEnginesRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ListPolicyEnginesResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyEngine;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyEngineStatus;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyStatus;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.TagResourceRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.TagResourceResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.UpdateGatewayRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.UpdateGatewayResponse;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The gateway and its policy engine are made by SDK calls rather than by CloudFormation, so
 * {@code Tags.of(app)} in the CDK app never reaches them - a tag aspect can only fill in the
 * {@code Tags} property of a resource CloudFormation itself owns, and all it owns here is the
 * opaque custom resource. Both therefore have to be tagged by hand, from a resource property.
 */
class GatewayTagsTest {

  private static final String GATEWAY_ARN =
      "arn:aws:bedrock-agentcore:eu-west-1:123456789012:gateway/order-management-gateway-abc";
  private static final String ENGINE_ARN =
      "arn:aws:bedrock-agentcore:eu-west-1:123456789012:policy-engine/OrderManagementGateway_abc";

  private static final Map<String, String> TAGS = Map.of("application", "spring-ai-aws-agentcore-exemplar");

  private HttpServer server;
  private String responseUrl;
  private StubControlPlane control;

  @BeforeEach
  void startResponseEndpoint() throws IOException {
    control = new StubControlPlane();
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/response", exchange -> {
      exchange.getRequestBody().readAllBytes();
      exchange.sendResponseHeaders(200, -1);
      exchange.close();
    });
    server.start();
    responseUrl = "http://" + InetAddress.getLoopbackAddress().getHostAddress()
        + ":" + server.getAddress().getPort() + "/response";
  }

  @AfterEach
  void stopResponseEndpoint() {
    server.stop(0);
  }

  @Test
  void readsTheTagsTheStackPassesAsAJsonObject() {
    assertEquals(Map.of("application", "exemplar", "environment", "dev"),
        GatewayProviderHandler.tags(Map.of("Tags", """
            {"application": "exemplar", "environment": "dev"}
            """)));
  }

  @Test
  void treatsAStackWithoutTagsAsHavingNone() {
    assertEquals(Map.of(), GatewayProviderHandler.tags(Map.of("GatewayName", "orders")));
    assertEquals(Map.of(), GatewayProviderHandler.tags(Map.of("Tags", "")));
  }

  @Test
  void tagsTheGatewayAndItsPolicyEngineOnCreate() {
    Map<String, Object> response =
        new GatewayProviderHandler(control).handleRequest(createEvent(), null);

    assertEquals(CustomResourceResponse.SUCCESS, response.get("Status"), control.calls.toString());
    assertEquals(TAGS, control.createGatewayTags, "the gateway was created untagged");
    assertEquals(TAGS, control.createPolicyEngineTags, "the policy engine was created untagged");
  }

  /**
   * UpdateGateway takes no tags, and an engine carried over from a previous deployment was not
   * created by this run, so both are tagged with a call of their own. That is also what lets a
   * deployment made before the tags were passed through pick them up.
   */
  @Test
  void tagsAnExistingGatewayAndPolicyEngineOnUpdate() {
    control.existingEngine = true;

    Map<String, Object> response =
        new GatewayProviderHandler(control).handleRequest(updateEvent(), null);

    assertEquals(CustomResourceResponse.SUCCESS, response.get("Status"), control.calls.toString());
    assertEquals(TAGS, control.tagged.get(GATEWAY_ARN), "the gateway was left untagged");
    assertEquals(TAGS, control.tagged.get(ENGINE_ARN), "the policy engine was left untagged");
  }

  /** A gateway whose stack passes no tags is created exactly as it was before. */
  @Test
  void asksForNoTaggingWhenTheStackPassesNone() {
    Map<String, Object> event = createEvent();
    @SuppressWarnings("unchecked")
    Map<String, Object> properties = (Map<String, Object>) event.get("ResourceProperties");
    properties.remove("Tags");

    Map<String, Object> response = new GatewayProviderHandler(control).handleRequest(event, null);

    assertEquals(CustomResourceResponse.SUCCESS, response.get("Status"), control.calls.toString());
    assertEquals(Map.of(), control.createGatewayTags);
    assertTrue(control.tagged.isEmpty(), "an untagged stack should not call TagResource");
  }

  private Map<String, Object> createEvent() {
    Map<String, Object> event = baseEvent();
    event.put("RequestType", "Create");
    return event;
  }

  private Map<String, Object> updateEvent() {
    Map<String, Object> event = baseEvent();
    event.put("RequestType", "Update");
    event.put("PhysicalResourceId", "order-management-gateway-abc");
    return event;
  }

  private Map<String, Object> baseEvent() {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("GatewayName", "order-management-gateway-abc");
    properties.put("GatewayDescription", "Gateway for Order Management Agent tools");
    properties.put("Tags", "{\"application\":\"spring-ai-aws-agentcore-exemplar\"}");
    properties.put("GatewayRoleArn", "arn:aws:iam::123456789012:role/execution");
    properties.put("CognitoDiscoveryUrl", "https://cognito/.well-known/openid-configuration");
    properties.put("CognitoClientId", "client-1");
    properties.put("PolicyEngineName", "OrderManagementGateway_abc");
    properties.put("PolicyEngineMode", "ENFORCE");
    properties.put("Policies",
        "[{\"name\":\"AllowCustomers\",\"statement\":\"permit(principal, action, resource);\"}]");
    properties.put("Targets",
        "[{\"name\":\"orders\",\"lambdaArn\":\"arn:orders\",\"toolSchema\":\"[]\"}]");

    Map<String, Object> event = new HashMap<>();
    event.put("ResponseURL", responseUrl);
    event.put("StackId", "arn:aws:cloudformation:eu-west-1:123456789012:stack/test/abc");
    event.put("RequestId", "request-1");
    event.put("LogicalResourceId", "OrderManagementGateway");
    event.put("ResourceProperties", properties);
    return event;
  }

  /** Records the tags the handler asked the control plane for, on each route they can arrive by. */
  private static final class StubControlPlane implements BedrockAgentCoreControlClient {

    private final List<String> calls = new java.util.ArrayList<>();
    private final Map<String, Map<String, String>> tagged = new LinkedHashMap<>();
    private Map<String, String> createGatewayTags;
    private Map<String, String> createPolicyEngineTags;
    private boolean existingEngine;

    @Override
    public CreateGatewayResponse createGateway(final CreateGatewayRequest request) {
      calls.add("createGateway");
      createGatewayTags = request.tags();
      return CreateGatewayResponse.builder()
          .gatewayId("order-management-gateway-abc")
          .gatewayArn(GATEWAY_ARN)
          .build();
    }

    @Override
    public UpdateGatewayResponse updateGateway(final UpdateGatewayRequest request) {
      calls.add("updateGateway");
      return UpdateGatewayResponse.builder().gatewayArn(GATEWAY_ARN).build();
    }

    @Override
    public GetGatewayResponse getGateway(final GetGatewayRequest request) {
      calls.add("getGateway");
      return GetGatewayResponse.builder()
          .gatewayArn(GATEWAY_ARN)
          .status(GatewayStatus.READY)
          .build();
    }

    @Override
    public CreateGatewayTargetResponse createGatewayTarget(final CreateGatewayTargetRequest request) {
      calls.add("createGatewayTarget");
      return CreateGatewayTargetResponse.builder().targetId("target-1").build();
    }

    @Override
    public ListGatewayTargetsResponse listGatewayTargets(final ListGatewayTargetsRequest request) {
      calls.add("listGatewayTargets");
      return ListGatewayTargetsResponse.builder().items(List.of()).build();
    }

    @Override
    public ListPolicyEnginesResponse listPolicyEngines(final ListPolicyEnginesRequest request) {
      calls.add("listPolicyEngines");
      if (!existingEngine) {
        return ListPolicyEnginesResponse.builder().policyEngines(List.of()).build();
      }
      return ListPolicyEnginesResponse.builder()
          .policyEngines(PolicyEngine.builder()
              .name("OrderManagementGateway_abc")
              .policyEngineId("OrderManagementGateway_abc")
              .policyEngineArn(ENGINE_ARN)
              .build())
          .build();
    }

    @Override
    public CreatePolicyEngineResponse createPolicyEngine(final CreatePolicyEngineRequest request) {
      calls.add("createPolicyEngine");
      createPolicyEngineTags = request.tags();
      return CreatePolicyEngineResponse.builder()
          .policyEngineId("OrderManagementGateway_abc")
          .policyEngineArn(ENGINE_ARN)
          .build();
    }

    @Override
    public GetPolicyEngineResponse getPolicyEngine(final GetPolicyEngineRequest request) {
      calls.add("getPolicyEngine");
      return GetPolicyEngineResponse.builder().status(PolicyEngineStatus.ACTIVE).build();
    }

    @Override
    public ListPoliciesResponse listPolicies(final ListPoliciesRequest request) {
      calls.add("listPolicies");
      return ListPoliciesResponse.builder().policies(List.of()).build();
    }

    @Override
    public CreatePolicyResponse createPolicy(final CreatePolicyRequest request) {
      calls.add("createPolicy");
      return CreatePolicyResponse.builder().policyId("policy-1").build();
    }

    @Override
    public GetPolicyResponse getPolicy(final GetPolicyRequest request) {
      calls.add("getPolicy");
      return GetPolicyResponse.builder().status(PolicyStatus.ACTIVE).build();
    }

    @Override
    public TagResourceResponse tagResource(final TagResourceRequest request) {
      calls.add("tagResource");
      tagged.put(request.resourceArn(), request.tags());
      return TagResourceResponse.builder().build();
    }

    @Override
    public String serviceName() {
      return "bedrock-agentcore-control";
    }

    @Override
    public void close() {
    }
  }
}
