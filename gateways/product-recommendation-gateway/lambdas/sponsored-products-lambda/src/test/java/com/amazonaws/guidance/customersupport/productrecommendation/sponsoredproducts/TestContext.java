package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import com.amazonaws.services.lambda.runtime.Client;
import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;

import java.util.Map;

/** Minimal {@link Context} stub that carries the gateway tool name, as the runtime does. */
record TestContext(String toolName) implements Context {

  @Override
  public ClientContext getClientContext() {
    if (toolName == null) {
      return null;
    }
    return new ClientContext() {
      @Override
      public Client getClient() {
        return null;
      }

      @Override
      public Map<String, String> getCustom() {
        return Map.of("bedrockAgentCoreToolName", toolName);
      }

      @Override
      public Map<String, String> getEnvironment() {
        return Map.of();
      }
    };
  }

  @Override
  public LambdaLogger getLogger() {
    return new LambdaLogger() {
      @Override
      public void log(String message) {
        // discarded in tests
      }

      @Override
      public void log(byte[] message) {
        // discarded in tests
      }
    };
  }

  @Override
  public String getAwsRequestId() {
    return "test-request-id";
  }

  @Override
  public String getLogGroupName() {
    return "test-log-group";
  }

  @Override
  public String getLogStreamName() {
    return "test-log-stream";
  }

  @Override
  public String getFunctionName() {
    return "sponsored-products";
  }

  @Override
  public String getFunctionVersion() {
    return "$LATEST";
  }

  @Override
  public String getInvokedFunctionArn() {
    return "arn:aws:lambda:eu-west-1:000000000000:function:sponsored-products";
  }

  @Override
  public CognitoIdentity getIdentity() {
    return null;
  }

  @Override
  public int getRemainingTimeInMillis() {
    return 30_000;
  }

  @Override
  public int getMemoryLimitInMB() {
    return 512;
  }
}
