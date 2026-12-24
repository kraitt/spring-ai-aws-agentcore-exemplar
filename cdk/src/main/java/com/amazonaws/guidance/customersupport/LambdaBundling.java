package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.BundlingOptions;
import software.amazon.awscdk.BundlingOutput;
import software.amazon.awscdk.DockerVolume;
import software.amazon.awscdk.services.lambda.Runtime;

import java.util.List;

/** Bundling used by the Java Lambda assets in this app. */
final class LambdaBundling {

  private LambdaBundling() {
  }

  /**
   * Builds the Java Lambda jar with Maven inside the SAM build image so that {@code cdk deploy}
   * needs no pre-build step. The local Maven cache is mounted to keep repeat synths fast.
   *
   * @param jarName the shaded jar produced by the module, as set by its {@code finalName}
   */
  static BundlingOptions maven(final String jarName) {
    return BundlingOptions.builder()
        .image(Runtime.JAVA_25.getBundlingImage())
        .user("root")
        .volumes(List.of(DockerVolume.builder()
            .hostPath(System.getProperty("user.home") + "/.m2")
            .containerPath("/root/.m2")
            .build()))
        .command(List.of("/bin/sh", "-c",
            "mkdir -p /build"
                + " && cp -r /asset-input/pom.xml /asset-input/src /build/"
                + " && cd /build"
                + " && mvn -B -q clean package"
                + " && cp target/" + jarName + " /asset-output/"))
        .outputType(BundlingOutput.ARCHIVED)
        .build();
  }
}
