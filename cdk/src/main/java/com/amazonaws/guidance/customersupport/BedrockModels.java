package com.amazonaws.guidance.customersupport;

import java.util.Map;

/**
 * The Bedrock model ids the stacks deploy against, read from the environment that
 * {@code cdk synth} / {@code cdk deploy} runs in. Each falls back to the default model
 * below when its variable is unset or blank.
 *
 * <p>
 * These are read at synth time, so the values are baked into the templates: set them the
 * same way on every deploy, or the next deploy without them reverts to the defaults. The
 * defaults are the EU cross-region inference profile for Nova Pro, which can only be invoked
 * from EU regions: set both variables when deploying elsewhere.
 */
final class BedrockModels {

  /**
   * The model the five sub-agents invoke directly, and the one the guardrail is described as
   * guarding. Passed to each sub-agent runtime as {@code BEDROCK_MODEL_ID}.
   */
  static final String AGENT_MODEL_ENV = "BEDROCK_AGENT_MODEL_ID";

  /** The model the supervisor invokes. Passed to its runtime as {@code BEDROCK_MODEL_ID}. */
  static final String SUPERVISOR_MODEL_ENV = "BEDROCK_SUPERVISOR_MODEL_ID";

  static final String DEFAULT_AGENT_MODEL_ID = "eu.amazon.nova-pro-v1:0";

  static final String DEFAULT_SUPERVISOR_MODEL_ID = "eu.amazon.nova-pro-v1:0";

  private BedrockModels() {
  }

  static String agentModelId() {
    return resolve(System.getenv(), AGENT_MODEL_ENV, DEFAULT_AGENT_MODEL_ID);
  }

  static String supervisorModelId() {
    return resolve(System.getenv(), SUPERVISOR_MODEL_ENV, DEFAULT_SUPERVISOR_MODEL_ID);
  }

  /** The named variable, trimmed, or the default when it is unset or blank. */
  static String resolve(final Map<String, String> environment, final String name,
      final String defaultValue) {
    String value = environment.get(name);
    return value == null || value.isBlank() ? defaultValue : value.trim();
  }
}
