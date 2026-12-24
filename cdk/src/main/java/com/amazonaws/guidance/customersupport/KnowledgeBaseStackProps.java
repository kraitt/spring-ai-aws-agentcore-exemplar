package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.StackProps;

import java.util.Objects;

public final class KnowledgeBaseStackProps implements StackProps {

  private final String environment;
  private final String description;

  private KnowledgeBaseStackProps(final Builder builder) {
    this.environment = Objects.requireNonNull(builder.environment, "environment is required");
    this.description = builder.description;
  }

  public String getEnvironment() {
    return environment;
  }

  @Override
  public String getDescription() {
    return description;
  }

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {
    private String environment;
    private String description;

    public Builder environment(final String environment) {
      this.environment = environment;
      return this;
    }

    public Builder description(final String description) {
      this.description = description;
      return this;
    }

    public KnowledgeBaseStackProps build() {
      return new KnowledgeBaseStackProps(this);
    }
  }
}
