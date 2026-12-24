package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.StackProps;

import java.util.Objects;

/**
 * Shared inputs for the four specialized agent stacks. Each agent takes the same
 * orchestrator-supplied wiring; {@code memoryId} and {@code knowledgeBaseId} are only
 * populated for the agents that use them.
 */
public final class AgentStackProps implements StackProps {

  final static String STACK_TAG = "application";
  final static String STACK_TAG_DEFAULT_VALUE = "spring-ai-aws-agentcore-exemplar";
  private final String orchestratorStackName;
  private final String executionRoleArn;
  private final String cognitoDiscoveryUrl;
  private final String cognitoClientId;
  private final String runtimeIdParameterName;
  private final String guardrailIdParameterName;
  private final String guardrailVersionParameterName;
  private final String memoryId;
  private final String knowledgeBaseId;
  private final String description;

  private AgentStackProps(final Builder builder) {
    this.orchestratorStackName =
        Objects.requireNonNull(builder.orchestratorStackName, "orchestratorStackName is required");
    this.executionRoleArn =
        Objects.requireNonNull(builder.executionRoleArn, "executionRoleArn is required");
    this.cognitoDiscoveryUrl =
        Objects.requireNonNull(builder.cognitoDiscoveryUrl, "cognitoDiscoveryUrl is required");
    this.cognitoClientId =
        Objects.requireNonNull(builder.cognitoClientId, "cognitoClientId is required");
    this.runtimeIdParameterName =
        Objects.requireNonNull(builder.runtimeIdParameterName, "runtimeIdParameterName is required");
    this.guardrailIdParameterName = Objects.requireNonNull(
        builder.guardrailIdParameterName, "guardrailIdParameterName is required");
    this.guardrailVersionParameterName = Objects.requireNonNull(
        builder.guardrailVersionParameterName, "guardrailVersionParameterName is required");
    this.memoryId = builder.memoryId;
    this.knowledgeBaseId = builder.knowledgeBaseId;
    this.description = builder.description;
  }

  public String getOrchestratorStackName() {
    return orchestratorStackName;
  }

  public String getExecutionRoleArn() {
    return executionRoleArn;
  }

  public String getCognitoDiscoveryUrl() {
    return cognitoDiscoveryUrl;
  }

  public String getCognitoClientId() {
    return cognitoClientId;
  }

  public String getRuntimeIdParameterName() {
    return runtimeIdParameterName;
  }

  public String getGuardrailIdParameterName() {
    return guardrailIdParameterName;
  }

  public String getGuardrailVersionParameterName() {
    return guardrailVersionParameterName;
  }

  public String getMemoryId() {
    return memoryId;
  }

  public String getKnowledgeBaseId() {
    return knowledgeBaseId;
  }

  @Override
  public String getDescription() {
    return description;
  }

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {
    private String orchestratorStackName;
    private String executionRoleArn;
    private String cognitoDiscoveryUrl;
    private String cognitoClientId;
    private String runtimeIdParameterName;
    private String guardrailIdParameterName;
    private String guardrailVersionParameterName;
    private String memoryId;
    private String knowledgeBaseId;
    private String description;

    public Builder orchestratorStackName(final String orchestratorStackName) {
      this.orchestratorStackName = orchestratorStackName;
      return this;
    }

    public Builder executionRoleArn(final String executionRoleArn) {
      this.executionRoleArn = executionRoleArn;
      return this;
    }

    public Builder cognitoDiscoveryUrl(final String cognitoDiscoveryUrl) {
      this.cognitoDiscoveryUrl = cognitoDiscoveryUrl;
      return this;
    }

    public Builder cognitoClientId(final String cognitoClientId) {
      this.cognitoClientId = cognitoClientId;
      return this;
    }

    public Builder runtimeIdParameterName(final String runtimeIdParameterName) {
      this.runtimeIdParameterName = runtimeIdParameterName;
      return this;
    }

    public Builder guardrailIdParameterName(final String guardrailIdParameterName) {
      this.guardrailIdParameterName = guardrailIdParameterName;
      return this;
    }

    public Builder guardrailVersionParameterName(final String guardrailVersionParameterName) {
      this.guardrailVersionParameterName = guardrailVersionParameterName;
      return this;
    }

    public Builder memoryId(final String memoryId) {
      this.memoryId = memoryId;
      return this;
    }

    public Builder knowledgeBaseId(final String knowledgeBaseId) {
      this.knowledgeBaseId = knowledgeBaseId;
      return this;
    }

    public Builder description(final String description) {
      this.description = description;
      return this;
    }

    public AgentStackProps build() {
      return new AgentStackProps(this);
    }
  }
}
