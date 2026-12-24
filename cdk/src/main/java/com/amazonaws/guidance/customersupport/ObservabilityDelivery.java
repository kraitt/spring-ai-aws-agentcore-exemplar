package com.amazonaws.guidance.customersupport;

import software.amazon.awscdk.Aws;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.services.logs.CfnDelivery;
import software.amazon.awscdk.services.logs.CfnDeliveryDestination;
import software.amazon.awscdk.services.logs.CfnDeliverySource;
import software.amazon.awscdk.services.logs.LogGroup;
import software.amazon.awscdk.services.logs.RetentionDays;
import software.constructs.Construct;

/**
 * Routes an AgentCore Memory or Gateway's logs and spans into CloudWatch.
 *
 * <p>AgentCore Runtime creates a log group for each agent by itself. Memory and Gateway
 * resources get no such treatment: they emit application logs and service spans, but with no
 * delivery configured both are simply discarded. That is the gap this construct closes, and
 * it is what makes a trace in the GenAI Observability console show the gateway tool call and
 * the memory retrieval alongside the model call, rather than an unexplained gap between them.
 *
 * <p>Each resource needs two independent delivery chains, since a source carries exactly one
 * log type:
 *
 * <pre>
 *   APPLICATION_LOGS --&gt; delivery --&gt; CloudWatch Logs group (owned here)
 *   TRACES           --&gt; delivery --&gt; X-Ray (service owned, indexed by Transaction Search)
 * </pre>
 *
 * <p>These are native CloudFormation resources rather than SDK custom resources, so
 * CloudFormation tears the deliveries down in dependency order on stack delete.
 *
 * <p>Requires {@link TransactionSearch} to be enabled for the account, otherwise the spans
 * are delivered but never indexed into anything searchable.
 */
final class ObservabilityDelivery extends Construct {

  /**
   * Long enough to investigate an incident from the previous week, short enough that a demo
   * account left running does not accrue meaningful log storage cost.
   */
  static final RetentionDays RETENTION = RetentionDays.TWO_WEEKS;

  /**
   * Wires both delivery chains for a gateway, whose ARN has to be assembled by hand.
   *
   * <p>The gateway custom resource provider returns the gateway id and nothing else, and
   * teaching it to return the ARN as well would mean changing a Lambda shared by every agent
   * stack for one caller's benefit. The ARN shape is fixed, so it is built here instead.
   *
   * @param gatewayId the {@code GatewayId} attribute of the gateway custom resource
   */
  static ObservabilityDelivery forGateway(final Construct scope, final String id,
      final String gatewayId, final String gatewayName) {
    String gatewayArn = "arn:aws:bedrock-agentcore:" + Aws.REGION + ":" + Aws.ACCOUNT_ID
        + ":gateway/" + gatewayId;
    return new ObservabilityDelivery(scope, id, gatewayArn, gatewayName);
  }

  /**
   * Wires both delivery chains for one resource.
   *
   * @param resourceArn the AgentCore Memory or Gateway to collect from
   * @param resourceName short name used for the log group path and the delivery source names,
   *     which must be unique within the account
   */
  ObservabilityDelivery(final Construct scope, final String id, final String resourceArn,
      final String resourceName) {
    super(scope, id);

    LogGroup logGroup = LogGroup.Builder.create(this, "LogGroup")
        // Matches the path the AgentCore console defaults to, so logs land where anyone
        // following the AWS documentation would look for them
        .logGroupName("/aws/vendedlogs/bedrock-agentcore/" + resourceName)
        .retention(RETENTION)
        // Demo infrastructure: leaving orphaned log groups behind would make a redeploy of
        // the same stack fail on the name already existing
        .removalPolicy(RemovalPolicy.DESTROY)
        .build();

    CfnDeliverySource logsSource = CfnDeliverySource.Builder.create(this, "LogsSource")
        .name(resourceName + "-logs-source")
        .logType("APPLICATION_LOGS")
        .resourceArn(resourceArn)
        .build();

    CfnDeliveryDestination logsDestination =
        CfnDeliveryDestination.Builder.create(this, "LogsDestination")
            .name(resourceName + "-logs-destination")
            .deliveryDestinationType("CWL")
            .destinationResourceArn(logGroup.getLogGroupArn())
            .build();

    CfnDelivery logsDelivery = CfnDelivery.Builder.create(this, "LogsDelivery")
        .deliverySourceName(logsSource.getName())
        .deliveryDestinationArn(logsDestination.getAttrArn())
        .build();

    // CloudFormation infers no ordering from the source name being a plain string
    logsDelivery.addDependency(logsSource);
    logsDelivery.addDependency(logsDestination);

    CfnDeliverySource tracesSource = CfnDeliverySource.Builder.create(this, "TracesSource")
        .name(resourceName + "-traces-source")
        .logType("TRACES")
        .resourceArn(resourceArn)
        .build();

    // X-Ray destinations carry no destinationResourceArn: the service owns where spans land,
    // and Transaction Search decides what gets indexed out of them.
    CfnDeliveryDestination tracesDestination =
        CfnDeliveryDestination.Builder.create(this, "TracesDestination")
            .name(resourceName + "-traces-destination")
            .deliveryDestinationType("XRAY")
            .build();

    CfnDelivery tracesDelivery = CfnDelivery.Builder.create(this, "TracesDelivery")
        .deliverySourceName(tracesSource.getName())
        .deliveryDestinationArn(tracesDestination.getAttrArn())
        .build();

    tracesDelivery.addDependency(tracesSource);
    tracesDelivery.addDependency(tracesDestination);
  }
}
