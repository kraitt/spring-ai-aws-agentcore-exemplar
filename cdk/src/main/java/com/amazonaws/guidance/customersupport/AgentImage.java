package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.services.ecr.assets.DockerImageAsset;
import software.amazon.awscdk.services.ecr.assets.Platform;
import software.constructs.Construct;

/** The container image assets for the agent runtimes in this app. */
final class AgentImage {

  /**
   * CDK context key selecting GraalVM native compilation over the JVM, for every agent and every
   * gateway tool Lambda at once: {@code cdk deploy -c nativeImage=true}.
   */
  private static final String NATIVE_IMAGE_CONTEXT_KEY = "nativeImage";

  private AgentImage() {
  }

  /**
   * Starts a runtime image asset for one agent, with the build path already chosen.
   *
   * <p>
   * Each agent module carries two Dockerfiles. {@code Dockerfile} is the default: Maven builds
   * the fat jar and the image is split into cacheable layers, which keeps redeploys cheap
   * during development. {@code Dockerfile.native} compiles the same sources to a GraalVM native
   * binary, trading a long build for a cold start the customer does not wait through.
   *
   * <p>
   * Switching the flag changes the asset hash, so the image is rebuilt and pushed rather than
   * reused. That is the intended behaviour: the two images have nothing in common.
   * @param scope the stack declaring the asset, also the source of the context flag
   * @param id the construct id for the asset
   * @param directory the agent module, relative to the cdk module
   * @return a builder the caller completes, so a stack can still add its own settings
   */
  static DockerImageAsset.Builder builder(final Construct scope, final String id,
      final String directory) {
    return DockerImageAsset.Builder.create(scope, id)
        .directory(directory)
        .file(useNativeImage(scope) ? "Dockerfile.native" : "Dockerfile")
        .platform(Platform.LINUX_ARM64); // AgentCore requires ARM64
  }

  /**
   * Whether this deployment was asked for native binaries. Read here rather than in each caller
   * so the agents and the gateway tool Lambdas cannot drift onto different flags - see
   * {@link ToolLambda}, which asks the same question about a Lambda's packaging.
   *
   * @param scope any construct in the app, since context is resolved up the tree
   */
  static boolean useNativeImage(final Construct scope) {
    Object nativeImageContext = scope.getNode().tryGetContext(NATIVE_IMAGE_CONTEXT_KEY);
    return nativeImageContext != null && Boolean.parseBoolean(nativeImageContext.toString());
  }
}
