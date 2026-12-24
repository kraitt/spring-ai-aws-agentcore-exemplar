package com.amazonaws.guidance.customersupport.gateway;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.databind.JsonNode;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.AuthorizerConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.AuthorizerType;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ConflictException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayTargetRequest;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreateGatewayTargetResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CredentialProviderConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CredentialProviderType;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CustomJWTAuthorizerConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GatewayPolicyEngineConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GatewayProtocolType;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GatewayStatus;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetGatewayResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.McpLambdaTargetConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.McpTargetConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ResourceNotFoundException;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.TargetConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.TargetSummary;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ToolSchema;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.UpdateGatewayResponse;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * CloudFormation custom resource provider for the AgentCore Gateway fronting an agent's tools.
 *
 * <p>Nothing here is specific to one agent: the gateway name, role, authorizer and Lambda targets
 * all arrive as resource properties, so every agent stack deploys this same provider.
 *
 * <h2>Lifecycle patterns (DO NOT BREAK)</h2>
 *
 * <p><b>CREATE</b> returns the gateway id as the PhysicalResourceId and includes TargetId in the
 * data so later operations can find it.
 *
 * <p><b>UPDATE</b> reuses the PhysicalResourceId carried on the event (the gateway id from
 * CREATE). Returning the same PhysicalResourceId is an update; returning a different one tells
 * CloudFormation the resource was replaced.
 *
 * <p><b>DELETE</b> cleans up using the PhysicalResourceId on the event and always aims to
 * return SUCCESS, so a half-deleted gateway cannot wedge stack deletion.
 *
 * <h2>Policy engine ordering (DO NOT BREAK)</h2>
 *
 * <p>A stack that declares {@code Policies} gets an AgentCore Policy engine, and an attached
 * engine authorizes every tool call the gateway serves. The engine is therefore built and its
 * policies made ACTIVE <em>before</em> the gateway is created or updated, never after: Cedar is
 * default-deny, so a gateway attached to an engine that has not caught up refuses every caller.
 *
 * <p>For the same reason UPDATE always passes {@code policyEngineConfiguration} through.
 * UpdateGateway replaces the configuration rather than merging into it, so omitting the field
 * would quietly detach the engine and drop the gateway back to its JWT authorizer alone.
 *
 * <p>Nothing carries the engine id between operations, so DELETE recovers it from the gateway's
 * own configuration before the gateway goes away. See {@link GatewayPolicies}.
 *
 * <h2>Tagging</h2>
 *
 * <p>The gateway and its policy engine are made by SDK calls rather than by CloudFormation, so a
 * tag aspect in the CDK app never reaches them - all CloudFormation owns here is the opaque
 * custom resource. Both are therefore tagged by hand from the {@code Tags} resource property.
 */
public class GatewayProviderHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  /** Only reached if a stack omits GatewayDescription; every stack in this app supplies one. */
  private static final String DEFAULT_GATEWAY_DESCRIPTION = "AgentCore Gateway";

  /** Gateway creation and deletion are asynchronous, so both are polled to completion. */
  private static final int MAX_POLL_ATTEMPTS = 30;
  private static final Duration POLL_INTERVAL = Duration.ofSeconds(2);

  private BedrockAgentCoreControlClient client;
  private Consumer<String> log = message -> { };

  public GatewayProviderHandler() {
    this(null);
  }

  /** Visible for testing, so a stubbed control plane client can be supplied. */
  GatewayProviderHandler(final BedrockAgentCoreControlClient client) {
    this.client = client;
  }

  @Override
  public Map<String, Object> handleRequest(final Map<String, Object> event, final Context context) {
    this.log = logger(context);

    String requestType = string(event.get("RequestType"));
    log.accept("Lambda handler started - RequestType: " + (requestType == null ? "UNKNOWN" : requestType));
    log.accept("Event keys: " + event.keySet());

    try {
      Map<String, Object> properties = properties(event);
      BedrockAgentCoreControlClient control = client();

      return switch (requestType == null ? "" : requestType) {
        case "Create" -> handleCreate(control, properties, event);
        case "Update" -> handleUpdate(control, properties, event);
        case "Delete" -> handleDelete(control, event);
        default -> respond(event, CustomResourceResponse.FAILED,
            "Unsupported RequestType: " + requestType, null, null);
      };
    } catch (Exception e) {
      log.accept("Error: " + e);
      return respond(event, CustomResourceResponse.FAILED, String.valueOf(e.getMessage()), null, null);
    }
  }

  /** Creates the gateway and configures each of its Lambda targets. */
  private Map<String, Object> handleCreate(
      final BedrockAgentCoreControlClient control,
      final Map<String, Object> properties,
      final Map<String, Object> event) {

    log.accept("Received properties: " + properties.keySet());

    String gatewayName = required(properties, "GatewayName");
    log.accept("Starting CREATE operation for gateway: " + gatewayName);

    Map<String, String> tags = tags(properties);

    // The engine is built before the gateway so its policies are already ACTIVE the moment the
    // gateway starts serving. An attached engine authorizes every call, so a gateway that came
    // up before its baseline permit existed would refuse its own tools until it caught up.
    GatewayPolicyEngineConfiguration policyEngine = policyEngine(control, properties, tags);

    log.accept("Creating new gateway...");
    // No lookup first - let the AWS API fail if a gateway of this name already exists
    CreateGatewayResponse gateway = control.createGateway(CreateGatewayRequest.builder()
        .name(gatewayName)
        .description(description(properties))
        .roleArn(required(properties, "GatewayRoleArn"))
        .protocolType(GatewayProtocolType.MCP)
        .authorizerType(AuthorizerType.CUSTOM_JWT)
        .authorizerConfiguration(authorizerConfiguration(properties))
        .policyEngineConfiguration(policyEngine)
        .tags(tags)
        .build());

    String gatewayId = gateway.gatewayId();
    log.accept("Created new gateway: " + gatewayId);

    waitForGatewayReady(control, gatewayId);

    List<GatewayTargetSpec> targets = targetSpecs(properties);
    log.accept("Creating " + targets.size() + " targets");

    String targetId = "existing";
    for (int i = 0; i < targets.size(); i++) {
      GatewayTargetSpec target = targets.get(i);
      log.accept("Creating target " + (i + 1) + "/" + targets.size() + ": " + target.name());
      targetId = createTarget(control, gatewayId, target);
      log.accept("Created target: " + target.name() + " (ID: " + targetId + ")");
    }

    log.accept("CREATE operation completed for gateway: " + gatewayId);
    return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, Map.of(
        "GatewayId", gatewayId,
        "TargetId", targetId));
  }

  /** Updates the gateway and adds any target that is not on it yet. */
  private Map<String, Object> handleUpdate(
      final BedrockAgentCoreControlClient control,
      final Map<String, Object> properties,
      final Map<String, Object> event) {

    log.accept("UPDATE - Properties keys: " + properties.keySet());

    String gatewayId = required(event, "PhysicalResourceId");
    log.accept("UPDATE - Processing gateway: " + gatewayId);

    Map<String, String> tags = tags(properties);

    // Policies are brought up to date before the gateway is, so enforcement never runs against
    // a half-applied set. UpdateGateway replaces the whole configuration rather than merging
    // into it, so leaving policyEngineConfiguration off here would silently detach the engine
    // and drop the gateway back to no authorization at all.
    GatewayPolicyEngineConfiguration policyEngine = policyEngine(control, properties, tags);

    log.accept("UPDATE - Updating gateway properties...");
    // name, protocolType and authorizerType are required on update even when unchanged
    UpdateGatewayResponse updated = control.updateGateway(builder -> builder
        .gatewayIdentifier(gatewayId)
        .name(required(properties, "GatewayName"))
        .description(description(properties))
        .roleArn(required(properties, "GatewayRoleArn"))
        .protocolType(GatewayProtocolType.MCP)
        .authorizerType(AuthorizerType.CUSTOM_JWT)
        .authorizerConfiguration(authorizerConfiguration(properties))
        .policyEngineConfiguration(policyEngine));
    log.accept("UPDATE - Gateway properties updated successfully");

    // UpdateGateway takes no tags, so the gateway is tagged with a call of its own. That is also
    // what lets a gateway deployed before its stack passed tags pick them up.
    tag(control, updated.gatewayArn(), tags);

    Map<String, String> existingTargets = new HashMap<>();
    try {
      log.accept("UPDATE - Listing existing targets for gateway: " + gatewayId);
      for (TargetSummary target : control.listGatewayTargets(b -> b.gatewayIdentifier(gatewayId)).items()) {
        existingTargets.put(target.name(), target.targetId());
        log.accept("UPDATE - Existing target: " + target.name() + " (ID: " + target.targetId() + ")");
      }
    } catch (Exception e) {
      log.accept("UPDATE - Could not list existing targets: " + e);
    }

    List<GatewayTargetSpec> targets = targetSpecs(properties);
    log.accept("UPDATE - Processing " + targets.size() + " targets from properties");

    for (int i = 0; i < targets.size(); i++) {
      GatewayTargetSpec target = targets.get(i);
      log.accept("UPDATE - Processing target " + (i + 1) + "/" + targets.size() + ": " + target.name());

      if (existingTargets.containsKey(target.name())) {
        log.accept("UPDATE - Target " + target.name() + " already exists, skipping");
        continue;
      }

      try {
        String targetId = createTarget(control, gatewayId, target);
        log.accept("UPDATE - Created target " + target.name() + ": " + targetId);
      } catch (ConflictException e) {
        log.accept("UPDATE - Target " + target.name() + " already exists, skipping");
      }
    }

    log.accept("UPDATE - Operation completed for gateway: " + gatewayId);
    return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId,
        Map.of("GatewayId", gatewayId));
  }

  /** Deletes every target and then the gateway itself. */
  private Map<String, Object> handleDelete(
      final BedrockAgentCoreControlClient control,
      final Map<String, Object> event) {

    String gatewayId = string(event.get("PhysicalResourceId"));
    if (gatewayId == null || gatewayId.isBlank()) {
      log.accept("No PhysicalResourceId provided for delete");
      return respond(event, CustomResourceResponse.SUCCESS, "",
          string(event.get("LogicalResourceId")), null);
    }

    // A CREATE that failed before CreateGateway had no gateway id to report, so its response
    // fell back to the logical id and the rollback DELETE arrives holding that. There is no
    // gateway behind it; asking the control plane only earns an error that would then strand
    // the stack in ROLLBACK_FAILED.
    if (gatewayId.equals(string(event.get("LogicalResourceId")))) {
      log.accept("DELETE - " + gatewayId + " is the logical id, so no gateway was ever created");
      return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, null);
    }

    log.accept("DELETE - Deleting gateway: " + gatewayId);

    // Read before deleting: the engine is only discoverable through the gateway that points at
    // it, and nothing carries its id between operations.
    String policyEngineId = attachedPolicyEngineId(control, gatewayId);

    try {
      deleteTargets(control, gatewayId);
    } catch (ResourceNotFoundException e) {
      log.accept("DELETE - Gateway " + gatewayId + " not found, already deleted");
      deletePolicyEngine(control, policyEngineId);
      return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, null);
    } catch (Exception e) {
      // Reported rather than raised: an orphaned target is a smaller problem than a stack that
      // cannot finish coming down. The message is the operator's cue to clean up by hand.
      log.accept("DELETE - Failed to delete targets, leaving them behind: " + e);
      return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, null);
    }

    try {
      control.deleteGateway(b -> b.gatewayIdentifier(gatewayId));
      log.accept("DELETE - Initiated gateway deletion: " + gatewayId);

      log.accept("DELETE - Waiting for gateway deletion to complete...");
      waitForGatewayDeleted(control, gatewayId);
      deletePolicyEngine(control, policyEngineId);
      return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, null);
    } catch (ResourceNotFoundException e) {
      log.accept("DELETE - Gateway " + gatewayId + " not found, already deleted");
      deletePolicyEngine(control, policyEngineId);
      return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, null);
    } catch (Exception e) {
      // As above: the gateway outliving its stack beats the stack being unable to delete.
      log.accept("DELETE - Failed to delete gateway, leaving it behind: " + e);
      return respond(event, CustomResourceResponse.SUCCESS, "", gatewayId, null);
    }
  }

  private void deleteTargets(final BedrockAgentCoreControlClient control, final String gatewayId) {
    List<TargetSummary> targets = control.listGatewayTargets(b -> b.gatewayIdentifier(gatewayId)).items();
    log.accept("DELETE - Found " + targets.size() + " targets to delete");

    for (TargetSummary target : targets) {
      control.deleteGatewayTarget(b -> b.gatewayIdentifier(gatewayId).targetId(target.targetId()));
      log.accept("DELETE - Deleted target: " + target.targetId());
    }

    if (targets.isEmpty()) {
      return;
    }

    // DeleteGatewayTarget is asynchronous (HTTP 202), so wait for the targets to disappear
    log.accept("DELETE - Waiting for targets to be fully deleted...");
    for (int attempt = 1; attempt <= MAX_POLL_ATTEMPTS; attempt++) {
      sleep(POLL_INTERVAL);
      try {
        List<TargetSummary> remaining =
            control.listGatewayTargets(b -> b.gatewayIdentifier(gatewayId)).items();
        if (remaining.isEmpty()) {
          log.accept("DELETE - All targets deleted successfully");
          return;
        }
        log.accept("DELETE - Attempt " + attempt + ": " + remaining.size() + " targets remaining");
      } catch (ResourceNotFoundException e) {
        log.accept("DELETE - Gateway not found, targets already deleted");
        return;
      }
    }
    log.accept("DELETE - Timeout waiting for targets to delete, proceeding anyway");
  }

  private void waitForGatewayReady(final BedrockAgentCoreControlClient control, final String gatewayId) {
    log.accept("Waiting for gateway to be READY...");
    for (int attempt = 1; attempt <= MAX_POLL_ATTEMPTS; attempt++) {
      GetGatewayResponse gateway = control.getGateway(b -> b.gatewayIdentifier(gatewayId));
      log.accept("Gateway status: " + gateway.statusAsString()
          + " (attempt " + attempt + "/" + MAX_POLL_ATTEMPTS + ")");

      if (gateway.status() == GatewayStatus.READY) {
        log.accept("Gateway is READY");
        return;
      }
      if (gateway.status() == GatewayStatus.FAILED) {
        throw new IllegalStateException("Gateway creation failed");
      }
      sleep(POLL_INTERVAL);
    }
    throw new IllegalStateException("Gateway did not become READY after "
        + MAX_POLL_ATTEMPTS * POLL_INTERVAL.toSeconds() + " seconds");
  }

  private void waitForGatewayDeleted(final BedrockAgentCoreControlClient control, final String gatewayId) {
    for (int attempt = 1; attempt <= MAX_POLL_ATTEMPTS; attempt++) {
      GetGatewayResponse gateway;
      try {
        gateway = control.getGateway(b -> b.gatewayIdentifier(gatewayId));
      } catch (ResourceNotFoundException e) {
        log.accept("DELETE - Gateway successfully deleted");
        return;
      }

      log.accept("DELETE - Gateway status: " + gateway.statusAsString()
          + " (attempt " + attempt + "/" + MAX_POLL_ATTEMPTS + ")");
      if (gateway.status() == GatewayStatus.FAILED) {
        throw new IllegalStateException("Gateway deletion failed");
      }
      sleep(POLL_INTERVAL);
    }
    throw new IllegalStateException("Gateway deletion did not complete after "
        + MAX_POLL_ATTEMPTS * POLL_INTERVAL.toSeconds() + " seconds");
  }

  private String createTarget(
      final BedrockAgentCoreControlClient control,
      final String gatewayId,
      final GatewayTargetSpec target) {

    CreateGatewayTargetResponse response = control.createGatewayTarget(CreateGatewayTargetRequest.builder()
        .gatewayIdentifier(gatewayId)
        .name(target.name())
        .targetConfiguration(TargetConfiguration.builder()
            .mcp(McpTargetConfiguration.builder()
                .lambda(McpLambdaTargetConfiguration.builder()
                    .lambdaArn(target.lambdaArn())
                    .toolSchema(ToolSchema.builder()
                        .inlinePayload(ToolSchemas.inlinePayload(target.toolSchema()))
                        .build())
                    .build())
                .build())
            .build())
        .credentialProviderConfigurations(CredentialProviderConfiguration.builder()
            .credentialProviderType(CredentialProviderType.GATEWAY_IAM_ROLE)
            .build())
        .build());

    return response.targetId();
  }

  /**
   * Builds the gateway's policy engine, creating it and its Cedar policies if needed.
   *
   * <p>Returns {@code null} for a stack that declares no policies, which leaves the gateway
   * unauthorized beyond its JWT authorizer - the behaviour every gateway here had before
   * policies existed, and still the behaviour of the ones that do not use them.
   */
  private GatewayPolicyEngineConfiguration policyEngine(
      final BedrockAgentCoreControlClient control,
      final Map<String, Object> properties,
      final Map<String, String> tags) {

    List<GatewayPolicies.PolicySpec> specs = GatewayPolicies.policySpecs(properties);
    if (specs.isEmpty()) {
      log.accept("No policies declared, leaving the gateway without a policy engine");
      return null;
    }

    String engineName = required(properties, "PolicyEngineName");
    GatewayPolicies.PolicyEngineHandle engine = GatewayPolicies.ensureEngine(
        control, engineName, string(properties.get("PolicyEngineDescription")), tags, log);

    // An engine carried over from a previous deployment was not created by this run, so it did
    // not pick up the tags CreatePolicyEngine would have given it.
    if (engine.existing()) {
      tag(control, engine.arn(), tags);
    }

    GatewayPolicies.reconcilePolicies(control, engine.id(), specs, log);

    String mode = string(properties.get("PolicyEngineMode"));
    log.accept("Attaching policy engine " + engine.id() + " in mode " + mode);
    return GatewayPolicies.configuration(engine.arn(), mode);
  }

  /** @return the id of the engine attached to this gateway, or {@code null} when it has none */
  private String attachedPolicyEngineId(
      final BedrockAgentCoreControlClient control, final String gatewayId) {

    try {
      GetGatewayResponse gateway = control.getGateway(b -> b.gatewayIdentifier(gatewayId));
      GatewayPolicyEngineConfiguration configuration = gateway.policyEngineConfiguration();
      return configuration == null
          ? null
          : GatewayPolicies.engineIdFromArn(configuration.arn());
    } catch (Exception e) {
      log.accept("DELETE - Could not read the gateway's policy engine: " + e);
      return null;
    }
  }

  /**
   * Tags a resource the control plane owns rather than CloudFormation.
   *
   * <p>A failure is logged rather than raised: tags are metadata, and losing them on one
   * deployment is a smaller problem than rolling a working gateway back over them.
   */
  private void tag(
      final BedrockAgentCoreControlClient control,
      final String resourceArn,
      final Map<String, String> tags) {

    if (tags.isEmpty() || resourceArn == null || resourceArn.isBlank()) {
      return;
    }
    try {
      control.tagResource(builder -> builder.resourceArn(resourceArn).tags(tags));
      log.accept("Tagged " + resourceArn + " with " + tags.keySet());
    } catch (Exception e) {
      log.accept("Could not tag " + resourceArn + ", leaving it untagged: " + e);
    }
  }

  private void deletePolicyEngine(
      final BedrockAgentCoreControlClient control, final String policyEngineId) {

    if (policyEngineId == null) {
      return;
    }
    GatewayPolicies.deleteEngine(control, policyEngineId, log);
  }

  private static AuthorizerConfiguration authorizerConfiguration(final Map<String, Object> properties) {
    return AuthorizerConfiguration.builder()
        .customJWTAuthorizer(CustomJWTAuthorizerConfiguration.builder()
            .allowedClients(required(properties, "CognitoClientId"))
            .discoveryUrl(required(properties, "CognitoDiscoveryUrl"))
            .build())
        .build();
  }

  /**
   * Reads the targets the stack passed in. {@code Targets} carries a JSON array; the older
   * single-target properties are still honoured for stacks that have not moved over.
   */
  static List<GatewayTargetSpec> targetSpecs(final Map<String, Object> properties) {
    String targets = string(properties.get("Targets"));
    if (targets == null) {
      return List.of(new GatewayTargetSpec(
          required(properties, "TargetName"),
          required(properties, "LambdaArn"),
          required(properties, "ToolSchema")));
    }

    JsonNode root = ToolSchemas.read(targets);
    if (!root.isArray()) {
      throw new IllegalArgumentException("Targets must be a JSON array");
    }

    List<GatewayTargetSpec> specs = new ArrayList<>();
    for (JsonNode target : root) {
      specs.add(new GatewayTargetSpec(
          target.path("name").asText(),
          target.path("lambdaArn").asText(),
          target.path("toolSchema").asText()));
    }
    return specs;
  }

  /**
   * Reads the tags the stack passed in. A resource property is a string, so {@code Tags} carries
   * a JSON object rather than a map.
   *
   * @return the declared tags, or an empty map for a stack that passes none
   */
  static Map<String, String> tags(final Map<String, Object> properties) {
    String tags = string(properties.get("Tags"));
    if (tags == null || tags.isBlank()) {
      return Map.of();
    }

    JsonNode root = ToolSchemas.read(tags);
    if (!root.isObject()) {
      throw new IllegalArgumentException("Tags must be a JSON object");
    }

    Map<String, String> declared = new LinkedHashMap<>();
    root.properties().forEach(tag -> declared.put(tag.getKey(), tag.getValue().asText()));
    return declared;
  }

  /** One Lambda target of the gateway, as described by the stack's resource properties. */
  record GatewayTargetSpec(String name, String lambdaArn, String toolSchema) {
  }

  private Map<String, Object> respond(
      final Map<String, Object> event,
      final String status,
      final String reason,
      final String physicalResourceId,
      final Map<String, String> data) {
    return CustomResourceResponse.send(event, status, reason, physicalResourceId, data, log);
  }

  private BedrockAgentCoreControlClient client() {
    if (client == null) {
      client = BedrockAgentCoreControlClient.builder()
          .httpClient(httpClient())
          .build();
    }
    return client;
  }

  /**
   * The Apache client rather than the smaller url-connection-client, because
   * {@code UpdatePolicy} and {@code UpdatePolicyEngine} are PATCH operations and the JDK's
   * {@code HttpURLConnection} the latter is built on refuses to send PATCH at all.
   *
   * <p>Visible for testing, so the client can be driven against a real socket - a stubbed
   * control plane cannot catch a method the transport will not send.
   */
  static SdkHttpClient httpClient() {
    return ApacheHttpClient.create();
  }

  private static Map<String, Object> properties(final Map<String, Object> event) {
    if (!(event.get("ResourceProperties") instanceof Map<?, ?> properties)) {
      throw new IllegalArgumentException("Event is missing ResourceProperties");
    }
    Map<String, Object> result = new LinkedHashMap<>();
    properties.forEach((key, value) -> result.put(String.valueOf(key), value));
    return result;
  }

  private static String description(final Map<String, Object> properties) {
    String description = string(properties.get("GatewayDescription"));
    return description == null ? DEFAULT_GATEWAY_DESCRIPTION : description;
  }

  private static String required(final Map<String, Object> source, final String key) {
    String value = string(source.get(key));
    if (value == null) {
      throw new IllegalArgumentException("Missing required property: " + key);
    }
    return value;
  }

  private static String string(final Object value) {
    return value == null ? null : String.valueOf(value);
  }

  private static void sleep(final Duration duration) {
    try {
      Thread.sleep(duration.toMillis());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while polling the gateway", e);
    }
  }

  private static Consumer<String> logger(final Context context) {
    if (context == null || context.getLogger() == null) {
      return message -> { };
    }
    return context.getLogger()::log;
  }
}
