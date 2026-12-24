package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.CfnResource;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.services.bedrockagentcore.CfnRuntime;
import software.amazon.awscdk.services.logs.LogGroup;
import software.constructs.IConstruct;

/**
 * Makes {@code cdk destroy} take the log groups with it.
 *
 * <p>Lambda and AgentCore Runtime both create their log groups themselves, on first write. No
 * stack owns a group made that way, so deleting the stack leaves it behind. The two need
 * different treatment:
 *
 * <ul>
 *   <li><strong>Lambda</strong> can be told which group to write to, so every function is given
 *       one its own stack declares.
 *   <li><strong>AgentCore Runtime</strong> cannot: it always writes to a group named after the
 *       generated runtime id. {@link RuntimeLogGroupCleanup} deletes that one instead.
 * </ul>
 *
 * <p>{@link ObservabilityDelivery} already owns the Memory and Gateway groups. The account-wide
 * {@code aws/spans} group that {@link TransactionSearch} writes to is shared with everything else
 * in the account, and is deliberately left alone.
 */
final class LogGroupCleanup {

  private LogGroupCleanup() {
  }

  /**
   * Covers every function and runtime under a construct. Call it once everything else has been
   * declared, since it only sees what already exists.
   *
   * <p>Walking the tree, rather than setting this where each function is declared, is what
   * reaches the helper functions CDK generates for itself, some of which expose no log group
   * setting.
   */
  static void applyTo(final IConstruct root) {
    // First, so that the functions this adds are given log groups by the second pass
    for (IConstruct construct : root.getNode().findAll()) {
      if (construct instanceof CfnRuntime runtime) {
        RuntimeLogGroupCleanup cleanup = new RuntimeLogGroupCleanup(Stack.of(runtime),
            runtime.getNode().getId() + "LogCleanup", runtime.getAgentRuntimeName());
        // Reads backwards, but deletion runs in reverse: this is what makes the cleanup wait
        // until the runtime is gone. Any earlier and the runtime would recreate the group.
        runtime.getNode().addDependency(cleanup);
      }
    }

    for (IConstruct construct : root.getNode().findAll()) {
      if (construct instanceof CfnResource resource
          && "AWS::Lambda::Function".equals(resource.getCfnResourceType())) {
        // No explicit name: an already deployed function has a /aws/lambda/<name> group, and
        // declaring that same name would fail the deploy on it already existing
        LogGroup logGroup = LogGroup.Builder.create(resource, "LogGroup")
            .retention(ObservabilityDelivery.RETENTION)
            .removalPolicy(RemovalPolicy.DESTROY)
            .build();
        resource.addPropertyOverride("LoggingConfig.LogGroup", logGroup.getLogGroupName());
      }
    }
  }
}
