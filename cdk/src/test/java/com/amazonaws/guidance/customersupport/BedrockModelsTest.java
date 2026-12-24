package com.amazonaws.guidance.customersupport;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Covers how a model id is read from the environment the CDK app runs in. */
class BedrockModelsTest {

  private static final String NAME = BedrockModels.AGENT_MODEL_ENV;
  private static final String DEFAULT = BedrockModels.DEFAULT_AGENT_MODEL_ID;

  @Test
  void usesTheDefaultWhenTheVariableIsUnset() {
    assertEquals(DEFAULT, BedrockModels.resolve(Map.of(), NAME, DEFAULT));
  }

  /** An exported-but-empty variable is how a shell usually "unsets" one in a script. */
  @Test
  void usesTheDefaultWhenTheVariableIsBlank() {
    assertEquals(DEFAULT, BedrockModels.resolve(Map.of(NAME, "  "), NAME, DEFAULT));
  }

  @Test
  void defaultsTheSupervisorToNovaPro() {
    assertEquals("eu.amazon.nova-pro-v1:0", BedrockModels.DEFAULT_SUPERVISOR_MODEL_ID);
  }

  @Test
  void usesTheVariableWhenItIsSet() {
    assertEquals("example.override-model",
        BedrockModels.resolve(Map.of(NAME, " example.override-model "), NAME, DEFAULT));
  }
}
