package com.amazonaws.guidance.customersupport;

import io.github.cdklabs.cdknag.NagPackSuppression;
import io.github.cdklabs.cdknag.NagSuppressions;
import software.amazon.awscdk.Aws;
import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.customresources.AwsCustomResource;
import software.amazon.awscdk.customresources.AwsCustomResourcePolicy;
import software.amazon.awscdk.customresources.AwsSdkCall;
import software.amazon.awscdk.customresources.PhysicalResourceId;
import software.amazon.awscdk.customresources.SdkCallsPolicyOptions;
import software.amazon.awscdk.services.bedrock.CfnDataSource;
import software.amazon.awscdk.services.bedrock.CfnKnowledgeBase;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.PolicyDocument;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.amazon.awscdk.services.iam.Role;
import software.amazon.awscdk.services.iam.ServicePrincipal;
import software.amazon.awscdk.services.kms.Key;
import software.amazon.awscdk.services.s3.BlockPublicAccess;
import software.amazon.awscdk.services.s3.Bucket;
import software.amazon.awscdk.services.s3.BucketEncryption;
import software.amazon.awscdk.services.s3.deployment.BucketDeployment;
import software.amazon.awscdk.services.s3.deployment.ISource;
import software.amazon.awscdk.services.s3.deployment.Source;
import software.amazon.awscdk.services.s3vectors.CfnIndex;
import software.amazon.awscdk.services.s3vectors.CfnVectorBucket;
import software.constructs.Construct;

import java.util.List;
import java.util.Map;

public class KnowledgeBaseStack extends Stack {

  private final CfnKnowledgeBase personalizationKnowledgeBase;
  private final CfnKnowledgeBase troubleshootingKnowledgeBase;
  private final CfnDataSource personalizationDataSource;
  private final CfnDataSource troubleshootingDataSource;
  private final Bucket personalizationDataBucket;
  private final Bucket troubleshootingDataBucket;
  private final CfnVectorBucket vectorBucket;

  public CfnKnowledgeBase getPersonalizationKnowledgeBase() {
    return personalizationKnowledgeBase;
  }

  public CfnKnowledgeBase getTroubleshootingKnowledgeBase() {
    return troubleshootingKnowledgeBase;
  }

  public CfnDataSource getPersonalizationDataSource() {
    return personalizationDataSource;
  }

  public CfnDataSource getTroubleshootingDataSource() {
    return troubleshootingDataSource;
  }

  public Bucket getPersonalizationDataBucket() {
    return personalizationDataBucket;
  }

  public Bucket getTroubleshootingDataBucket() {
    return troubleshootingDataBucket;
  }

  public CfnVectorBucket getVectorBucket() {
    return vectorBucket;
  }

  public KnowledgeBaseStack(final Construct scope, final String id, final KnowledgeBaseStackProps props) {
    super(scope, id, props);

    final String environment = props.getEnvironment();

    // KMS Key for encryption
    Key kmsKey = Key.Builder.create(this, "KnowledgeBaseKey")
        .description("KMS key for Knowledge Base encryption")
        .enableKeyRotation(true)
        .removalPolicy(RemovalPolicy.DESTROY)
        .build();

    // S3 Vectors performs asynchronous background indexing under its own service principal
    // rather than the caller's identity, so the indexing service must be granted kms:Decrypt
    // in the key's *resource* policy. Without this, CreateIndex fails with AccessDenied
    // ("Insufficient access to perform asynchronous indexing"). The SourceArn/SourceAccount
    // conditions confine the grant to vector buckets in this account, and the encryption
    // context condition confines it to S3 Vectors requests.
    kmsKey.addToResourcePolicy(PolicyStatement.Builder.create()
        .sid("AllowS3VectorsServicePrincipal")
        .effect(Effect.ALLOW)
        .principals(List.of(new ServicePrincipal("indexing.s3vectors.amazonaws.com")))
        .actions(List.of("kms:Decrypt"))
        .resources(List.of("*"))
        .conditions(Map.of(
            "ArnLike", Map.of("aws:SourceArn",
                "arn:" + Aws.PARTITION + ":s3vectors:" + Aws.REGION + ":" + Aws.ACCOUNT_ID + ":bucket/*"),
            "StringEquals", Map.of("aws:SourceAccount", Aws.ACCOUNT_ID),
            "ForAnyValue:StringEquals", Map.of("kms:EncryptionContextKeys",
                List.of("aws:s3vectors:arn", "aws:s3vectors:resource-id"))))
        .build());

    // S3 Access Logs Bucket (for server access logging)
    Bucket accessLogsBucket = Bucket.Builder.create(this, "AccessLogsBucket")
        .bucketName("agentcore-access-logs-" + environment + "-" + Aws.ACCOUNT_ID + "-" + Aws.REGION)
        .encryption(BucketEncryption.KMS)
        .encryptionKey(kmsKey)
        .blockPublicAccess(BlockPublicAccess.BLOCK_ALL)
        .removalPolicy(RemovalPolicy.DESTROY)
        .autoDeleteObjects(true)
        .enforceSsl(true)
        .build();

    // S3 Buckets for data
    // Includes region in name to prevent collisions across multi-region deployments
    this.personalizationDataBucket = Bucket.Builder.create(this, "PersonalizationDataBucket")
        .bucketName("agentcore-personalization-data-" + environment + "-" + Aws.ACCOUNT_ID + "-" + Aws.REGION)
        .encryption(BucketEncryption.KMS)
        .encryptionKey(kmsKey)
        .blockPublicAccess(BlockPublicAccess.BLOCK_ALL)
        .removalPolicy(RemovalPolicy.DESTROY)
        .autoDeleteObjects(true)
        .enforceSsl(true)
        .serverAccessLogsBucket(accessLogsBucket)
        .serverAccessLogsPrefix("personalization-data-access-logs/")
        .build();

    this.troubleshootingDataBucket = Bucket.Builder.create(this, "TroubleshootingDataBucket")
        .bucketName("agentcore-troubleshooting-data-" + environment + "-" + Aws.ACCOUNT_ID + "-" + Aws.REGION)
        .encryption(BucketEncryption.KMS)
        .encryptionKey(kmsKey)
        .blockPublicAccess(BlockPublicAccess.BLOCK_ALL)
        .removalPolicy(RemovalPolicy.DESTROY)
        .autoDeleteObjects(true)
        .enforceSsl(true)
        .serverAccessLogsBucket(accessLogsBucket)
        .serverAccessLogsPrefix("troubleshooting-data-access-logs/")
        .build();

    // S3 Vectors bucket backing both knowledge bases. Vector bucket names are unique
    // per account and Region; the Region is kept in the name to match the convention
    // used by the data buckets above.
    this.vectorBucket = CfnVectorBucket.Builder.create(this, "VectorBucket")
        .vectorBucketName("agentcore-kb-vectors-" + environment + "-" + Aws.ACCOUNT_ID + "-" + Aws.REGION)
        .encryptionConfiguration(CfnVectorBucket.EncryptionConfigurationProperty.builder()
            .sseType("aws:kms")
            .kmsKeyArn(kmsKey.getKeyArn())
            .build())
        .build();

    this.vectorBucket.applyRemovalPolicy(RemovalPolicy.DESTROY);

    // One vector index per knowledge base. Bedrock stores the chunk text in the
    // AMAZON_BEDROCK_TEXT metadata key, which must be declared non-filterable so it
    // does not count against the (much smaller) filterable metadata budget.
    String personalizationIndexName = "personalization-index";
    String troubleshootingIndexName = "troubleshooting-index";

    CfnIndex personalizationIndex = CfnIndex.Builder.create(this, "PersonalizationIndex")
        .vectorBucketArn(this.vectorBucket.getAttrVectorBucketArn())
        .indexName(personalizationIndexName)
        .dataType("float32")
        .dimension(1024)
        .distanceMetric("cosine")
        .metadataConfiguration(CfnIndex.MetadataConfigurationProperty.builder()
            .nonFilterableMetadataKeys(List.of("AMAZON_BEDROCK_TEXT"))
            .build())
        .build();

    CfnIndex troubleshootingIndex = CfnIndex.Builder.create(this, "TroubleshootingIndex")
        .vectorBucketArn(this.vectorBucket.getAttrVectorBucketArn())
        .indexName(troubleshootingIndexName)
        .dataType("float32")
        .dimension(1024)
        .distanceMetric("cosine")
        .metadataConfiguration(CfnIndex.MetadataConfigurationProperty.builder()
            .nonFilterableMetadataKeys(List.of("AMAZON_BEDROCK_TEXT"))
            .build())
        .build();

    // Create Bedrock service role (after the vector indexes are defined)
    Role bedrockServiceRole = Role.Builder.create(this, "BedrockServiceRole")
        .assumedBy(new ServicePrincipal("bedrock.amazonaws.com"))
        .description("Service role for Bedrock Knowledge Base")
        .inlinePolicies(Map.of("BedrockKnowledgeBasePolicy", PolicyDocument.Builder.create()
            .statements(List.of(
                // S3 Vectors permissions, scoped to the two indexes this stack owns
                PolicyStatement.Builder.create()
                    .effect(Effect.ALLOW)
                    .actions(List.of(
                        "s3vectors:PutVectors",
                        "s3vectors:GetVectors",
                        "s3vectors:DeleteVectors",
                        "s3vectors:QueryVectors",
                        "s3vectors:GetIndex"))
                    .resources(List.of(
                        personalizationIndex.getAttrIndexArn(),
                        troubleshootingIndex.getAttrIndexArn()))
                    .build(),
                // S3 permissions for data sources
                PolicyStatement.Builder.create()
                    .effect(Effect.ALLOW)
                    .actions(List.of("s3:GetObject", "s3:ListBucket", "s3:GetBucketLocation"))
                    .resources(List.of(
                        this.personalizationDataBucket.getBucketArn(),
                        this.troubleshootingDataBucket.getBucketArn()))
                    .build(),
                // Bedrock model invocation
                PolicyStatement.Builder.create()
                    .effect(Effect.ALLOW)
                    .actions(List.of("bedrock:InvokeModel"))
                    .resources(List.of(
                        "arn:aws:bedrock:" + getRegion()
                            + "::foundation-model/amazon.titan-embed-text-v2:0"))
                    .build(),
                // KMS permissions
                PolicyStatement.Builder.create()
                    .effect(Effect.ALLOW)
                    .actions(List.of("kms:Decrypt", "kms:GenerateDataKey"))
                    .resources(List.of(kmsKey.getKeyArn()))
                    .build()))
            .build()))
        .build();

    // Grant S3 read permissions using CDK's built-in methods
    this.personalizationDataBucket.grantRead(bedrockServiceRole);
    this.troubleshootingDataBucket.grantRead(bedrockServiceRole);

    // Suppress legitimate S3 wildcards required for bucket/object access
    NagSuppressions.addResourceSuppressions(bedrockServiceRole, List.of(
        NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("S3 read access requires wildcard permissions for bucket operations and object access"
                + " patterns")
            .appliesTo(List.of(
                "Action::s3:GetBucket*",
                "Action::s3:GetObject*",
                "Action::s3:List*",
                "Resource::<PersonalizationDataBucket804E7780.Arn>/*",
                "Resource::<TroubleshootingDataBucketD4405A62.Arn>/*"))
            .build()),
        true);


    // Knowledge Bases
    this.personalizationKnowledgeBase =
        CfnKnowledgeBase.Builder.create(this, "PersonalizationKnowledgeBase")
            .name("PersonalizationKB-" + environment)
            .description("Knowledge base for customer browsing history and personalization data")
            .roleArn(bedrockServiceRole.getRoleArn())
            .knowledgeBaseConfiguration(CfnKnowledgeBase.KnowledgeBaseConfigurationProperty.builder()
                .type("VECTOR")
                .vectorKnowledgeBaseConfiguration(
                    CfnKnowledgeBase.VectorKnowledgeBaseConfigurationProperty.builder()
                        .embeddingModelArn("arn:aws:bedrock:" + getRegion()
                            + "::foundation-model/amazon.titan-embed-text-v2:0")
                        .build())
                .build())
            .storageConfiguration(CfnKnowledgeBase.StorageConfigurationProperty.builder()
                .type("S3_VECTORS")
                // The index ARN already identifies the vector bucket, so it is supplied
                // on its own rather than alongside vectorBucketArn/indexName.
                .s3VectorsConfiguration(
                    CfnKnowledgeBase.S3VectorsConfigurationProperty.builder()
                        .indexArn(personalizationIndex.getAttrIndexArn())
                        .build())
                .build())
            .build();

    this.troubleshootingKnowledgeBase =
        CfnKnowledgeBase.Builder.create(this, "TroubleshootingKnowledgeBase")
            .name("TroubleshootingKB-" + environment)
            .description("Knowledge base for FAQs and troubleshooting guides")
            .roleArn(bedrockServiceRole.getRoleArn())
            .knowledgeBaseConfiguration(CfnKnowledgeBase.KnowledgeBaseConfigurationProperty.builder()
                .type("VECTOR")
                .vectorKnowledgeBaseConfiguration(
                    CfnKnowledgeBase.VectorKnowledgeBaseConfigurationProperty.builder()
                        .embeddingModelArn("arn:aws:bedrock:" + getRegion()
                            + "::foundation-model/amazon.titan-embed-text-v2:0")
                        .build())
                .build())
            .storageConfiguration(CfnKnowledgeBase.StorageConfigurationProperty.builder()
                .type("S3_VECTORS")
                .s3VectorsConfiguration(
                    CfnKnowledgeBase.S3VectorsConfigurationProperty.builder()
                        .indexArn(troubleshootingIndex.getAttrIndexArn())
                        .build())
                .build())
            .build();

    // Data Sources
    this.personalizationDataSource = CfnDataSource.Builder.create(this, "PersonalizationDataSource")
        .knowledgeBaseId(this.personalizationKnowledgeBase.getAttrKnowledgeBaseId())
        .name("PersonalizationS3DataSource-" + environment)
        // RETAIN so teardown does not depend on the vector store still being
        // reachable. With the default (DELETE), Bedrock tries to purge vectors
        // from an index CloudFormation may already have removed, which fails the
        // data source delete and blocks the whole stack from being deleted.
        .dataDeletionPolicy("RETAIN")
        .dataSourceConfiguration(CfnDataSource.DataSourceConfigurationProperty.builder()
            .type("S3")
            .s3Configuration(CfnDataSource.S3DataSourceConfigurationProperty.builder()
                .bucketArn(this.personalizationDataBucket.getBucketArn())
                .inclusionPrefixes(List.of("browsing-history/"))
                .build())
            .build())
        .build();

    this.troubleshootingDataSource = CfnDataSource.Builder.create(this, "TroubleshootingDataSource")
        .knowledgeBaseId(this.troubleshootingKnowledgeBase.getAttrKnowledgeBaseId())
        .name("TroubleshootingS3DataSource-" + environment)
        // RETAIN for the same reason as the personalization data source above.
        .dataDeletionPolicy("RETAIN")
        .dataSourceConfiguration(CfnDataSource.DataSourceConfigurationProperty.builder()
            .type("S3")
            .s3Configuration(CfnDataSource.S3DataSourceConfigurationProperty.builder()
                .bucketArn(this.troubleshootingDataBucket.getBucketArn())
                .inclusionPrefixes(List.of("faqs/"))
                .build())
            .build())
        .build();

    // Deploy sample data to S3 buckets
    String personalizationDataPath = "../knowledge-base-data/browsing-history";
    String troubleshootingDataPath = "../knowledge-base-data/faqs";

    BucketDeployment.Builder.create(this, "PersonalizationDataDeployment")
        .sources(List.<ISource>of(Source.asset(personalizationDataPath)))
        .destinationBucket(this.personalizationDataBucket)
        .destinationKeyPrefix("browsing-history/")
        .build();

    BucketDeployment.Builder.create(this, "TroubleshootingDataDeployment")
        .sources(List.<ISource>of(Source.asset(troubleshootingDataPath)))
        .destinationBucket(this.troubleshootingDataBucket)
        .destinationKeyPrefix("faqs/")
        .build();

    // Trigger ingestion jobs after data deployment
    AwsCustomResource personalizationIngestion =
        AwsCustomResource.Builder.create(this, "PersonalizationIngestion")
            .onCreate(AwsSdkCall.builder()
                .service("BedrockAgent")
                .action("startIngestionJob")
                .parameters(Json.map(
                    "knowledgeBaseId", this.personalizationKnowledgeBase.getAttrKnowledgeBaseId(),
                    "dataSourceId", this.personalizationDataSource.getAttrDataSourceId()))
                .physicalResourceId(PhysicalResourceId.fromResponse("ingestionJob.ingestionJobId"))
                .build())
            .policy(AwsCustomResourcePolicy.fromSdkCalls(SdkCallsPolicyOptions.builder()
                .resources(AwsCustomResourcePolicy.ANY_RESOURCE)
                .build()))
            .build();

    AwsCustomResource troubleshootingIngestion =
        AwsCustomResource.Builder.create(this, "TroubleshootingIngestion")
            .onCreate(AwsSdkCall.builder()
                .service("BedrockAgent")
                .action("startIngestionJob")
                .parameters(Json.map(
                    "knowledgeBaseId", this.troubleshootingKnowledgeBase.getAttrKnowledgeBaseId(),
                    "dataSourceId", this.troubleshootingDataSource.getAttrDataSourceId()))
                .physicalResourceId(PhysicalResourceId.fromResponse("ingestionJob.ingestionJobId"))
                .build())
            .policy(AwsCustomResourcePolicy.fromSdkCalls(SdkCallsPolicyOptions.builder()
                .resources(AwsCustomResourcePolicy.ANY_RESOURCE)
                .build()))
            .build();

    // Ensure ingestion happens after data deployment
    personalizationIngestion.getNode().addDependency(this.personalizationDataSource);
    troubleshootingIngestion.getNode().addDependency(this.troubleshootingDataSource);

    // Outputs
    CfnOutput.Builder.create(this, "PersonalizationKnowledgeBaseId")
        .value(this.personalizationKnowledgeBase.getAttrKnowledgeBaseId())
        .exportName(getStackName() + "-PersonalizationKnowledgeBaseId")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingKnowledgeBaseId")
        .value(this.troubleshootingKnowledgeBase.getAttrKnowledgeBaseId())
        .exportName(getStackName() + "-TroubleshootingKnowledgeBaseId")
        .build();

    CfnOutput.Builder.create(this, "PersonalizationDataBucketName")
        .value(this.personalizationDataBucket.getBucketName())
        .exportName(getStackName() + "-PersonalizationDataBucketName")
        .build();

    CfnOutput.Builder.create(this, "TroubleshootingDataBucketName")
        .value(this.troubleshootingDataBucket.getBucketName())
        .exportName(getStackName() + "-TroubleshootingDataBucketName")
        .build();

    CfnOutput.Builder.create(this, "VectorBucketName")
        .value(this.vectorBucket.getVectorBucketName())
        .exportName(getStackName() + "-VectorBucketName")
        .build();

    // CDK-nag suppressions for CDK-generated deployment resources only
    // These are temporary deployment helpers, not runtime application resources
    NagSuppressions.addResourceSuppressionsByPath(this, List.of(
        "/KnowledgeBaseStack/Custom::CDKBucketDeployment8693BB64968944B69AAFB0CC9EB8756C/ServiceRole",
        "/KnowledgeBaseStack/Custom::CDKBucketDeployment8693BB64968944B69AAFB0CC9EB8756C/ServiceRole/DefaultPolicy",
        "/KnowledgeBaseStack/AWS679f53fac002430cb0da5b7982bd2287/ServiceRole",
        "/KnowledgeBaseStack/PersonalizationIngestion/CustomResourcePolicy",
        "/KnowledgeBaseStack/TroubleshootingIngestion/CustomResourcePolicy"),
        List.of());

    // Granular CDK-nag suppressions for specific CDK-generated violations
    // BucketDeployment managed policy requirement
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/Custom::CDKBucketDeployment8693BB64968944B69AAFB0CC9EB8756C/ServiceRole",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK BucketDeployment requires AWSLambdaBasicExecutionRole for deployment operations")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // BucketDeployment wildcard permissions for S3 and KMS operations
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/Custom::CDKBucketDeployment8693BB64968944B69AAFB0CC9EB8756C/ServiceRole/DefaultPolicy",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("CDK BucketDeployment requires S3 and KMS wildcards for file deployment operations")
            .appliesTo(List.of(
                "Action::s3:GetBucket*",
                "Action::s3:GetObject*",
                "Action::s3:List*",
                "Action::s3:Abort*",
                "Action::s3:DeleteObject*",
                "Action::kms:GenerateDataKey*",
                "Action::kms:ReEncrypt*",
                "Resource::arn:<AWS::Partition>:s3:::cdk-hnb659fds-assets-<AWS::AccountId>-<AWS::Region>/*",
                "Resource::<PersonalizationDataBucket804E7780.Arn>/*",
                "Resource::<TroubleshootingDataBucketD4405A62.Arn>/*"))
            .build()));

    // CDK Lambda helper managed policy requirement
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/AWS679f53fac002430cb0da5b7982bd2287/ServiceRole",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM4")
            .reason("CDK-generated Lambda requires AWSLambdaBasicExecutionRole for CloudWatch logging")
            .appliesTo(List.of(
                "Policy::arn:<AWS::Partition>:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"))
            .build()));

    // Custom resource policies for Bedrock ingestion operations
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/PersonalizationIngestion/CustomResourcePolicy",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("Bedrock knowledge base ingestion requires wildcard resource permissions")
            .appliesTo(List.of("Resource::*"))
            .build()));

    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/TroubleshootingIngestion/CustomResourcePolicy",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-IAM5")
            .reason("Bedrock knowledge base ingestion requires wildcard resource permissions")
            .appliesTo(List.of("Resource::*"))
            .build()));

    // Suppress Lambda runtime warnings for CDK-managed functions
    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/AWS679f53fac002430cb0da5b7982bd2287/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("CDK-managed Lambda function runtime is controlled by CDK version, not user code")
            .build()));

    NagSuppressions.addResourceSuppressionsByPath(this,
        "/KnowledgeBaseStack/Custom::CDKBucketDeployment8693BB64968944B69AAFB0CC9EB8756C/Resource",
        List.of(NagPackSuppression.builder()
            .id("AwsSolutions-L1")
            .reason("CDK BucketDeployment Lambda runtime is controlled by CDK version, not user code")
            .build()));
  }
}
