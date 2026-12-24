package com.amazonaws.guidance.customersupport.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import software.amazon.awssdk.services.bedrockagentcorecontrol.BedrockAgentCoreControlClient;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CedarPolicy;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.CreatePolicyEngineResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GatewayPolicyEngineConfiguration;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GatewayPolicyEngineMode;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetPolicyEngineResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.GetPolicyResponse;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.Policy;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyDefinition;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyEngine;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyEngineStatus;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyStatus;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.PolicyValidationMode;
import software.amazon.awssdk.services.bedrockagentcorecontrol.model.ResourceNotFoundException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The AgentCore Policy engine that authorizes every tool call made through a gateway.
 *
 * <p>A policy engine holds Cedar policies and is attached to a gateway through the gateway's
 * {@code policyEngineConfiguration}. Once attached in {@code ENFORCE} mode it sits in front of
 * every tool call, so the rules below are not optional detail - getting them wrong takes the
 * gateway down for every caller rather than the one it was meant to stop.
 *
 * <h2>Cedar is default-deny (DO NOT BREAK)</h2>
 *
 * <p>An engine with only {@code forbid} policies denies <em>everything</em>: Cedar allows a call
 * only when some {@code permit} matches and no {@code forbid} does. Any stack that forbids one
 * caller must therefore also carry a baseline {@code permit} for the rest, which is why the
 * policies arrive as a list rather than one statement.
 *
 * <h2>Validation findings are asynchronous</h2>
 *
 * <p>{@code CreatePolicy} returns {@code CREATING} and the Cedar analyzer runs afterwards, so a
 * rejected policy surfaces as a {@code CREATE_FAILED} status rather than an exception. Every
 * create and update here is polled to a terminal status and a failure is raised with the
 * analyzer's own reason attached, otherwise a deployment would report success over an engine
 * whose policies never took effect.
 *
 * <p>The analyzer also rejects deliberately broad statements under its default
 * {@code FAIL_ON_ANY_FINDINGS} mode - a blanket permit is reported as "Overly Permissive" and a
 * blanket forbid as "Overly Restrictive". Both are true of a gateway-wide allow/deny pair, so
 * such statements have to declare {@code IGNORE_ALL_FINDINGS} in their spec.
 */
final class GatewayPolicies {

  /** Engine and policy creation are asynchronous, so both are polled to a terminal status. */
  private static final int MAX_POLL_ATTEMPTS = 30;
  private static final Duration POLL_INTERVAL = Duration.ofSeconds(2);

  private GatewayPolicies() {
  }

  /**
   * One Cedar policy as the stack declares it.
   *
   * @param name unique within the account, not just within the engine, so stacks qualify it
   * @param description shown against the policy in the console, optional
   * @param statement the Cedar statement itself
   * @param validationMode {@code IGNORE_ALL_FINDINGS} for statements the analyzer objects to on
   * breadth alone; {@code FAIL_ON_ANY_FINDINGS} (the API default) otherwise
   */
  record PolicySpec(String name, String description, String statement, String validationMode) {
  }

  /**
   * Reads the policies the stack passed in.
   *
   * @return the declared policies, or an empty list when the stack configures no policy engine
   */
  static List<PolicySpec> policySpecs(final Map<String, Object> properties) {
    Object policies = properties.get("Policies");
    if (policies == null || String.valueOf(policies).isBlank()) {
      return List.of();
    }

    JsonNode root = ToolSchemas.read(String.valueOf(policies));
    if (!root.isArray()) {
      throw new IllegalArgumentException("Policies must be a JSON array");
    }

    List<PolicySpec> specs = new ArrayList<>();
    for (JsonNode policy : root) {
      String name = policy.path("name").asText();
      if (name.isBlank()) {
        throw new IllegalArgumentException("Every policy needs a name");
      }
      String statement = policy.path("statement").asText();
      if (statement.isBlank()) {
        throw new IllegalArgumentException("Policy " + name + " has no statement");
      }
      specs.add(new PolicySpec(
          name,
          policy.path("description").asText(null),
          statement,
          policy.path("validationMode").asText(null)));
    }
    return specs;
  }

  /**
   * Finds the engine of this name or creates it, and leaves it {@code ACTIVE}.
   *
   * <p>Creation is not attempted blind on update: the engine name is immutable and unique, so a
   * second create would conflict with the engine the previous deployment made.
   *
   * @param tags applied as the engine is created; an engine an earlier deployment created is
   * tagged by its caller instead, because CreatePolicyEngine never runs for it
   * @return the engine's id and ARN
   */
  static PolicyEngineHandle ensureEngine(
      final BedrockAgentCoreControlClient control,
      final String name,
      final String description,
      final Map<String, String> tags,
      final Consumer<String> log) {

    PolicyEngineHandle existing = findEngine(control, name);
    if (existing != null) {
      log.accept("Policy engine " + name + " already exists: " + existing.id());
      waitForEngineActive(control, existing.id(), log);
      return existing;
    }

    log.accept("Creating policy engine: " + name);
    CreatePolicyEngineResponse created = control.createPolicyEngine(builder -> builder
        .name(name)
        .description(description)
        .tags(tags));

    log.accept("Created policy engine: " + created.policyEngineId());
    waitForEngineActive(control, created.policyEngineId(), log);
    return new PolicyEngineHandle(created.policyEngineId(), created.policyEngineArn(), false);
  }

  /** @return the engine of this name, or {@code null} when the account has none */
  private static PolicyEngineHandle findEngine(
      final BedrockAgentCoreControlClient control, final String name) {

    String nextToken = null;
    do {
      final String token = nextToken;
      var response = control.listPolicyEngines(builder -> builder.nextToken(token));
      for (PolicyEngine engine : response.policyEngines()) {
        if (name.equals(engine.name())) {
          return new PolicyEngineHandle(engine.policyEngineId(), engine.policyEngineArn(), true);
        }
      }
      nextToken = response.nextToken();
    } while (nextToken != null && !nextToken.isBlank());

    return null;
  }

  /**
   * Brings the engine's policies in line with what the stack declares.
   *
   * <p>Policies already on the engine are updated in place rather than replaced, because a
   * delete-then-create would leave the engine briefly holding no {@code permit} at all - and an
   * attached engine with no permit denies every caller while that window is open.
   *
   * <p>Policies on the engine that the stack no longer declares are removed last, once their
   * replacements are active.
   */
  static void reconcilePolicies(
      final BedrockAgentCoreControlClient control,
      final String engineId,
      final List<PolicySpec> specs,
      final Consumer<String> log) {

    Map<String, String> existing = policyIdsByName(control, engineId);
    log.accept("Policy engine " + engineId + " holds " + existing.size()
        + " policies, stack declares " + specs.size());

    for (PolicySpec spec : specs) {
      String policyId = existing.remove(spec.name());
      if (policyId == null) {
        policyId = control.createPolicy(builder -> builder
            .policyEngineId(engineId)
            .name(spec.name())
            .description(spec.description())
            .definition(definition(spec))
            .validationMode(validationMode(spec))).policyId();
        log.accept("Created policy " + spec.name() + ": " + policyId);
      } else {
        final String id = policyId;
        control.updatePolicy(builder -> builder
            .policyEngineId(engineId)
            .policyId(id)
            .definition(definition(spec))
            .validationMode(validationMode(spec)));
        log.accept("Updated policy " + spec.name() + ": " + policyId);
      }
      waitForPolicyActive(control, engineId, policyId, spec.name(), log);
    }

    existing.forEach((name, policyId) -> {
      log.accept("Deleting policy the stack no longer declares: " + name);
      control.deletePolicy(builder -> builder.policyEngineId(engineId).policyId(policyId));
    });
  }

  /** @return the id of every policy on the engine, keyed by its name */
  private static Map<String, String> policyIdsByName(
      final BedrockAgentCoreControlClient control, final String engineId) {

    Map<String, String> policies = new LinkedHashMap<>();
    String nextToken = null;
    do {
      final String token = nextToken;
      var response = control.listPolicies(builder -> builder
          .policyEngineId(engineId)
          .nextToken(token));
      for (Policy policy : response.policies()) {
        policies.put(policy.name(), policy.policyId());
      }
      nextToken = response.nextToken();
    } while (nextToken != null && !nextToken.isBlank());

    return policies;
  }

  /** Attaches the engine to a gateway, in the enforcement mode the stack asked for. */
  static GatewayPolicyEngineConfiguration configuration(final String engineArn, final String mode) {
    return GatewayPolicyEngineConfiguration.builder()
        .arn(engineArn)
        .mode(mode == null || mode.isBlank() ? GatewayPolicyEngineMode.ENFORCE.toString() : mode)
        .build();
  }

  /**
   * Deletes the engine and everything in it.
   *
   * <p>Called while a stack is coming down, so like the rest of the delete path it reports what
   * went wrong and returns rather than throwing - a policy engine that outlives its stack is a
   * far smaller problem than a stack that cannot finish deleting.
   */
  static void deleteEngine(
      final BedrockAgentCoreControlClient control,
      final String engineId,
      final Consumer<String> log) {

    try {
      policyIdsByName(control, engineId).forEach((name, policyId) -> {
        control.deletePolicy(builder -> builder.policyEngineId(engineId).policyId(policyId));
        log.accept("DELETE - Deleted policy: " + name);
      });
      control.deletePolicyEngine(builder -> builder.policyEngineId(engineId));
      log.accept("DELETE - Deleted policy engine: " + engineId);
    } catch (ResourceNotFoundException e) {
      log.accept("DELETE - Policy engine " + engineId + " not found, already deleted");
    } catch (Exception e) {
      log.accept("DELETE - Failed to delete policy engine " + engineId + ": " + e);
    }
  }

  /**
   * Reads the engine id out of a policy engine ARN.
   *
   * <p>Delete only receives the properties and the gateway id, so the engine is recovered from
   * the gateway's own configuration rather than remembered between operations.
   *
   * @return the engine id, or {@code null} when the ARN is absent or malformed
   */
  static String engineIdFromArn(final String engineArn) {
    if (engineArn == null || engineArn.isBlank()) {
      return null;
    }
    int separator = engineArn.lastIndexOf('/');
    return separator < 0 ? null : engineArn.substring(separator + 1);
  }

  private static PolicyDefinition definition(final PolicySpec spec) {
    return PolicyDefinition.fromCedar(CedarPolicy.builder().statement(spec.statement()).build());
  }

  private static String validationMode(final PolicySpec spec) {
    return spec.validationMode() == null || spec.validationMode().isBlank()
        ? PolicyValidationMode.FAIL_ON_ANY_FINDINGS.toString()
        : spec.validationMode();
  }

  private static void waitForEngineActive(
      final BedrockAgentCoreControlClient control,
      final String engineId,
      final Consumer<String> log) {

    for (int attempt = 1; attempt <= MAX_POLL_ATTEMPTS; attempt++) {
      GetPolicyEngineResponse engine = control.getPolicyEngine(b -> b.policyEngineId(engineId));
      if (engine.status() == PolicyEngineStatus.ACTIVE) {
        log.accept("Policy engine is ACTIVE: " + engineId);
        return;
      }
      if (engine.status() == PolicyEngineStatus.CREATE_FAILED
          || engine.status() == PolicyEngineStatus.UPDATE_FAILED) {
        throw new IllegalStateException("Policy engine " + engineId + " failed: "
            + engine.statusReasons());
      }
      log.accept("Policy engine status: " + engine.statusAsString()
          + " (attempt " + attempt + "/" + MAX_POLL_ATTEMPTS + ")");
      sleep(POLL_INTERVAL);
    }
    throw new IllegalStateException("Policy engine " + engineId + " did not become ACTIVE after "
        + MAX_POLL_ATTEMPTS * POLL_INTERVAL.toSeconds() + " seconds");
  }

  /**
   * Polls one policy to a terminal status.
   *
   * <p>A rejected Cedar statement lands here rather than on the create call, so the analyzer's
   * reasons are carried into the failure - without them a deployment fails with nothing to say
   * which statement the analyzer objected to, or why.
   */
  private static void waitForPolicyActive(
      final BedrockAgentCoreControlClient control,
      final String engineId,
      final String policyId,
      final String policyName,
      final Consumer<String> log) {

    for (int attempt = 1; attempt <= MAX_POLL_ATTEMPTS; attempt++) {
      GetPolicyResponse policy = control.getPolicy(b -> b
          .policyEngineId(engineId)
          .policyId(policyId));

      if (policy.status() == PolicyStatus.ACTIVE) {
        log.accept("Policy is ACTIVE: " + policyName);
        return;
      }
      if (policy.status() == PolicyStatus.CREATE_FAILED
          || policy.status() == PolicyStatus.UPDATE_FAILED) {
        throw new IllegalStateException("Policy " + policyName + " was rejected: "
            + policy.statusReasons());
      }
      log.accept("Policy " + policyName + " status: " + policy.statusAsString()
          + " (attempt " + attempt + "/" + MAX_POLL_ATTEMPTS + ")");
      sleep(POLL_INTERVAL);
    }
    throw new IllegalStateException("Policy " + policyName + " did not become ACTIVE after "
        + MAX_POLL_ATTEMPTS * POLL_INTERVAL.toSeconds() + " seconds");
  }

  /**
   * An engine's id, for the policy calls, and its ARN, for attaching it to the gateway.
   *
   * @param existing {@code true} when an earlier deployment created the engine, which is what
   * tells the caller the engine still needs tagging
   */
  record PolicyEngineHandle(String id, String arn, boolean existing) {
  }

  private static void sleep(final Duration duration) {
    try {
      Thread.sleep(duration.toMillis());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while polling the policy engine", e);
    }
  }
}
