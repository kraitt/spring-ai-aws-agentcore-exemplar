package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.Aws;
import software.amazon.awscdk.customresources.AwsCustomResource;
import software.amazon.awscdk.customresources.AwsCustomResourcePolicy;
import software.amazon.awscdk.customresources.AwsSdkCall;
import software.amazon.awscdk.customresources.PhysicalResourceId;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.constructs.Construct;

import java.util.List;

/**
 * Turns on CloudWatch Transaction Search, the one-time prerequisite for AgentCore
 * observability.
 *
 * <p>Without it the GenAI Observability console shows nothing: the agents' spans are still
 * exported and still land in CloudWatch Logs, but nothing indexes them into traces, and
 * AgentCore refuses to deliver spans to an agent's own log group.
 *
 * <p>Three calls, none of which CloudFormation models as a resource:
 * <ul>
 *   <li>a CloudWatch Logs resource policy letting X-Ray write spans into the span log
 *       groups</li>
 *   <li>{@code UpdateTraceSegmentDestination}, pointing trace segments at CloudWatch Logs
 *       rather than at X-Ray's own store</li>
 *   <li>{@code UpdateIndexingRule}, which decides what fraction of spans become searchable
 *       traces</li>
 * </ul>
 *
 * <h2>Why there is no onDelete</h2>
 *
 * <p>Transaction Search is account-and-region-wide state, not stack-scoped. Reverting it on
 * {@code cdk destroy} would silently break every other agent, APM workload, and Application
 * Signals dashboard in the same account. Turning it off is cheap to do deliberately and
 * expensive to do by accident, so this construct only ever turns it on. Tearing down the
 * stack leaves it enabled; that is the intended behaviour, not an oversight.
 *
 * <p>Deploying into an account that already has Transaction Search enabled is a no-op rather
 * than an error. Two of the three calls are naturally idempotent; {@code
 * UpdateTraceSegmentDestination} is not, and is made so by ignoring the error it raises when
 * the destination it is asked for is the one already in force. Because the state is
 * account-wide, that is the normal path on every deploy after the first, not an edge case.
 */
final class TransactionSearch extends Construct {

  /**
   * Percentage of spans indexed as searchable traces.
   *
   * <p>The service default is 1%, which is sensible for high-volume production traffic and
   * useless for a demo: a walkthrough sends a handful of turns and would almost certainly
   * find none of them in the console. Indexing is the billed part of Transaction Search, so
   * anyone adapting this for sustained production traffic should lower it.
   */
  private static final Number INDEXED_SAMPLING_PERCENTAGE = 100;

  TransactionSearch(final Construct scope, final String id) {
    super(scope, id);

    // One grant covering all three calls, rather than letting each custom resource derive its
    // own from the SDK call it makes.
    //
    // Deriving them per call is the natural thing to write, and it loses a race. Each
    // AwsCustomResource emits its own AWS::IAM::Policy against the shared provider role, and
    // the dependency chain at the foot of this constructor staggers them, so every grant is
    // created seconds before the call that needs it. IAM is eventually consistent: a deploy
    // was denied UpdateIndexingRule 17 seconds after being granted it, having succeeded on
    // the deploy before with the same template, while the sibling call whose grant had 21
    // seconds went through. Granting everything on the first resource moves all three to the
    // head of the chain, roughly a minute ahead of the last call.
    //
    // The role ends up able to do exactly what it could before - these three actions are the
    // union of the three derived policies - so this trades no privilege for the headroom. It
    // also stops the grants depending on CDK inferring an IAM action name from an SDK call
    // name, which is not always the same string.
    AwsCustomResourcePolicy policy = AwsCustomResourcePolicy.fromStatements(List.of(
        PolicyStatement.Builder.create()
            .effect(Effect.ALLOW)
            .actions(List.of(
                "logs:PutResourcePolicy",
                "xray:UpdateTraceSegmentDestination",
                "xray:UpdateIndexingRule"))
            // Transaction Search is account-and-region-wide state; none of the three APIs
            // takes a resource ARN to scope to.
            .resources(List.of("*"))
            .build()));

    // X-Ray writes spans into these two log groups on the account's behalf. Both are service
    // owned and are created on first write, so they cannot be declared as CDK log groups.
    String spansLogGroup =
        "arn:aws:logs:" + Aws.REGION + ":" + Aws.ACCOUNT_ID + ":log-group:aws/spans:*";
    String applicationSignalsLogGroup = "arn:aws:logs:" + Aws.REGION + ":" + Aws.ACCOUNT_ID
        + ":log-group:/aws/application-signals/data:*";

    String policyDocument = Json.stringify(Json.map(
        "Version", "2012-10-17",
        "Statement", List.of(Json.map(
            "Sid", "TransactionSearchXRayAccess",
            "Effect", "Allow",
            "Principal", Json.map("Service", "xray.amazonaws.com"),
            "Action", "logs:PutLogEvents",
            "Resource", List.of(spansLogGroup, applicationSignalsLogGroup),
            // Confused-deputy guards: only this account's X-Ray may use the grant
            "Condition", Json.map(
                "ArnLike", Json.map(
                    "aws:SourceArn", "arn:aws:xray:" + Aws.REGION + ":" + Aws.ACCOUNT_ID + ":*"),
                "StringEquals", Json.map("aws:SourceAccount", Aws.ACCOUNT_ID))))));

    AwsSdkCall putResourcePolicy = AwsSdkCall.builder()
        .service("CloudWatchLogs")
        .action("putResourcePolicy")
        .parameters(Json.map(
            "policyName", "TransactionSearchXRayAccess",
            "policyDocument", policyDocument))
        .physicalResourceId(PhysicalResourceId.of("transaction-search-resource-policy"))
        .build();

    AwsCustomResource resourcePolicy = AwsCustomResource.Builder.create(this, "ResourcePolicy")
        .onCreate(putResourcePolicy)
        // Re-applied on update so an edited policy document converges rather than drifting
        .onUpdate(putResourcePolicy)
        .policy(policy)
        .build();

    AwsSdkCall updateDestination = AwsSdkCall.builder()
        .service("XRay")
        .action("updateTraceSegmentDestination")
        .parameters(Json.map("Destination", "CloudWatchLogs"))
        .physicalResourceId(PhysicalResourceId.of("transaction-search-segment-destination"))
        // Alone among the three calls, this one rejects a no-op: asking for the destination
        // that is already in force fails with InvalidRequestException, "The destination is
        // already set to CloudWatchLogs". Since Destination is a constant here, that is the
        // only invalid request this call can make, so treating it as success is safe --
        // a missing permission still surfaces as AccessDeniedException and still fails.
        .ignoreErrorCodesMatching("InvalidRequestException")
        .build();

    AwsCustomResource segmentDestination =
        AwsCustomResource.Builder.create(this, "SegmentDestination")
            .onCreate(updateDestination)
            .onUpdate(updateDestination)
            .policy(policy)
            .build();

    AwsSdkCall updateIndexingRule = AwsSdkCall.builder()
        .service("XRay")
        .action("updateIndexingRule")
        .parameters(Json.map(
            "Name", "Default",
            "Rule", Json.map("Probabilistic", Json.map(
                "DesiredSamplingPercentage", INDEXED_SAMPLING_PERCENTAGE))))
        .physicalResourceId(PhysicalResourceId.of("transaction-search-indexing-rule"))
        .build();

    AwsCustomResource indexingRule = AwsCustomResource.Builder.create(this, "IndexingRule")
        .onCreate(updateIndexingRule)
        .onUpdate(updateIndexingRule)
        .policy(policy)
        .build();

    // X-Ray rejects the CloudWatch Logs destination until it can write to the log groups, and
    // the indexing rule only means anything once segments are going there.
    segmentDestination.getNode().addDependency(resourcePolicy);
    indexingRule.getNode().addDependency(segmentDestination);
  }
}
