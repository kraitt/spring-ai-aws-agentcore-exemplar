package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.Duration;
import software.amazon.awscdk.services.ecr.assets.Platform;
import software.amazon.awscdk.services.lambda.Architecture;
import software.amazon.awscdk.services.lambda.AssetImageCodeProps;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.DockerImageCode;
import software.amazon.awscdk.services.lambda.DockerImageFunction;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.s3.assets.AssetOptions;
import software.constructs.Construct;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Lambdas the AgentCore Gateways expose to the agents as tools.
 *
 * <p>Each one is deployed one of two ways, chosen by the same {@code nativeImage} context flag
 * that chooses between the agents' two images - see {@link AgentImage}, and
 * {@code NATIVE_IMAGE=true ./scripts/deploy-infrastructure.sh}:
 *
 * <ul>
 *   <li><strong>Default.</strong> A shaded jar, built by Maven in the SAM build image and run on
 *       the managed Java runtime. Cheap to build and quick to redeploy, and cold-starts a JVM.
 *   <li><strong>Native.</strong> A GraalVM binary in a container image, built by
 *       {@code gateways/Dockerfile.native} and run on the custom runtime. The binary <em>is</em>
 *       the runtime: it carries the invocation loop itself, from {@code lambda-native-runtime},
 *       and starts in single-digit milliseconds. A tool call is an agent turn the customer is
 *       waiting on, so what the flag really buys here is a cold start they do not sit through.
 * </ul>
 *
 * <p>The two produce different function types, but {@link DockerImageFunction} is a
 * {@link Function}, so a stack takes the same steps either way - which is what lets the flag
 * switch the packaging of a live function in place, keeping its name, its role and the gateway
 * target pointing at it.
 */
final class ToolLambda {

  /** The build context of the native image: both the Lambda modules and the runtime they link. */
  private static final String GATEWAYS_DIR = "../gateways";

  /** One parameterised Dockerfile serves every tool, named relative to {@link #GATEWAYS_DIR}. */
  private static final String NATIVE_DOCKERFILE = "Dockerfile.native";

  /** A tool call happens inside an agent turn, so none of them is allowed to run long. */
  private static final Duration TIMEOUT = Duration.seconds(30);

  private static final Number MEMORY_SIZE = 512;

  /** Every tool module, so that an image can exclude the six it does not build. */
  private static final List<String> MODULE_DIRS = List.of(
      GATEWAYS_DIR + "/order-management-gateway/lambdas/orders",
      GATEWAYS_DIR + "/order-management-gateway/lambdas/inventory",
      GATEWAYS_DIR + "/personalization-gateway/lambdas/customer-database",
      GATEWAYS_DIR + "/personalization-gateway/lambdas/browsing-kb",
      GATEWAYS_DIR + "/product-recommendation-gateway/lambdas/sponsored-products",
      GATEWAYS_DIR + "/product-recommendation-gateway/lambdas/organic-products",
      GATEWAYS_DIR + "/troubleshooting-gateway/lambdas/kb-query");

  private ToolLambda() {
  }

  /**
   * Declares a tool Lambda, packaged whichever way the flag selects. What a tool needs on top -
   * its environment, its Bedrock permissions, the gateway's permission to invoke it - is added by
   * the caller afterwards, since that is identical between the two.
   *
   * @param scope the stack declaring the function, also the source of the context flag
   * @param id the construct id, which is what holds the function's identity across a mode switch
   * @param moduleDir the Lambda module, relative to the cdk module
   * @param handler the {@code Class::method} handler the managed runtime loads; the native binary
   *     names its handler at compile time and is not given this
   * @param jarName the shaded jar the module produces, as set by its {@code finalName}
   */
  static Function create(final Construct scope, final String id, final String moduleDir,
      final String handler, final String jarName) {
    if (AgentImage.useNativeImage(scope)) {
      return nativeFunction(scope, id, moduleDir);
    }
    return Function.Builder.create(scope, id)
        .runtime(Runtime.JAVA_25)
        .handler(handler)
        .code(Code.fromAsset(moduleDir, AssetOptions.builder()
            // Local Maven output must not feed into the asset hash
            .exclude(List.of("target"))
            .bundling(LambdaBundling.maven(jarName))
            .build()))
        .timeout(TIMEOUT)
        .memorySize(MEMORY_SIZE)
        .build();
  }

  /**
   * The container image packaging. Neither a runtime nor a handler is set: an image function has
   * neither, and the image's entry point is the compiled binary.
   *
   * <p>ARM64 to match the binary, which is built for Graviton because that is what the build
   * hosts and the agents' images already are.
   */
  private static Function nativeFunction(final Construct scope, final String id,
      final String moduleDir) {
    return DockerImageFunction.Builder.create(scope, id)
        .code(DockerImageCode.fromImageAsset(GATEWAYS_DIR, AssetImageCodeProps.builder()
            .file(NATIVE_DOCKERFILE)
            .buildArgs(Map.of("LAMBDA_MODULE", moduleUnderGateways(moduleDir)))
            .platform(Platform.LINUX_ARM64)
            .exclude(everythingBut(moduleDir))
            .build()))
        .architecture(Architecture.ARM_64)
        .timeout(TIMEOUT)
        .memorySize(MEMORY_SIZE)
        .build();
  }

  /** The module path the Dockerfile's {@code LAMBDA_MODULE} argument is written against. */
  private static String moduleUnderGateways(final String moduleDir) {
    return moduleDir.substring(GATEWAYS_DIR.length() + 1);
  }

  /**
   * All seven images share one build context, so without this each would hash the whole
   * {@code gateways} directory and one edit would rebuild all seven - seven native compilations
   * for a change to one tool. Excluding the modules an image does not build puts its asset hash
   * back on the sources it is actually made of.
   */
  private static List<String> everythingBut(final String moduleDir) {
    List<String> excluded = new ArrayList<>(List.of("**/target"));
    MODULE_DIRS.stream()
        .filter(candidate -> !candidate.equals(moduleDir))
        .map(ToolLambda::moduleUnderGateways)
        .forEach(excluded::add);
    return excluded;
  }
}
