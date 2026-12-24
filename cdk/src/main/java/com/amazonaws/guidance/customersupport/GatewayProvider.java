package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.Duration;
import software.amazon.awscdk.services.iam.IRole;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.s3.assets.AssetOptions;
import software.constructs.Construct;

import java.util.List;

/**
 * The CloudFormation custom resource provider that creates each agent's AgentCore Gateway.
 *
 * <p>One Java module serves every agent stack - the gateway name, role, authorizer and targets
 * are all passed as resource properties - so the asset and handler are declared once here.
 */
final class GatewayProvider {

  /**
   * Resolved against the directory the CDK app runs from, which is this module's own - {@code
   * cdk.json} sits here and its {@code app} command is run in place. Moving either this module
   * or the provider breaks the asset with no compile error, since the link is a path rather
   * than a dependency.
   */
  private static final String ASSET_DIR = "shared/gateway-provider";

  private static final String JAR_NAME = "gateway-provider-lambda.jar";

  private static final String HANDLER =
      "com.amazonaws.guidance.customersupport.gateway.GatewayProviderHandler::handleRequest";

  private GatewayProvider() {
  }

  /**
   * Adds the provider function to a stack.
   *
   * @param role grants the provider the AgentCore and PassRole permissions it needs
   */
  static Function function(final Construct scope, final String id, final IRole role) {
    return Function.Builder.create(scope, id)
        .runtime(Runtime.JAVA_25)
        .handler(HANDLER)
        .code(Code.fromAsset(ASSET_DIR, AssetOptions.builder()
            // Local Maven output must not feed into the asset hash
            .exclude(List.of("target"))
            .bundling(LambdaBundling.maven(JAR_NAME))
            .build()))
        .role(role)
        // Gateway create and delete are polled for up to a minute each, on a cold start
        .timeout(Duration.minutes(5))
        .memorySize(1024)
        .build();
  }
}
