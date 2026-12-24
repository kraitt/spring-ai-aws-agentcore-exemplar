# Infrastructure

The AWS CDK app that deploys everything else in this repository: seven CloudFormation stacks
covering six agent runtimes, five AgentCore Gateways, seven tool Lambdas, two knowledge bases,
a Cognito user pool, a guardrail, and the observability wiring that makes a
trace legible.

Everything here is Java. `cdk deploy` compiles it, runs it, and the program prints
CloudFormation templates.

---

## Table of contents

- [If you have not used CDK before](#if-you-have-not-used-cdk-before)
- [Module layout](#module-layout)
- [The stacks](#the-stacks)
- [How the stacks are wired together](#how-the-stacks-are-wired-together)
- [Prerequisites](#prerequisites)
- [Deploying](#deploying)
- [Context flags](#context-flags)
- [What gets built at deploy time](#what-gets-built-at-deploy-time)
- [Custom resources, and why there are so many](#custom-resources-and-why-there-are-so-many)
- [The fingerprint pattern](#the-fingerprint-pattern)
- [Identity and IAM](#identity-and-iam)
- [Observability](#observability)
- [cdk-nag](#cdk-nag)
- [Stack outputs](#stack-outputs)
- [Tests](#tests)
- [Teardown](#teardown)
- [Troubleshooting](#troubleshooting)

---

## If you have not used CDK before

CloudFormation deploys AWS resources from a JSON/YAML template. Writing those templates by hand
is miserable at this size — this app synthesizes over 150 resources across seven stacks. The **AWS Cloud
Development Kit (CDK)** lets you write a *program* that emits the template instead, so you get
types, loops, constants, and unit tests.

The vocabulary you need to read this module:

| Term | What it means here |
|---|---|
| **App** | The whole program. [`CustomerSupportAssistantApp`](src/main/java/com/amazonaws/guidance/customersupport/CustomerSupportAssistantApp.java) — a plain `main` method. |
| **Stack** | One CloudFormation stack, and the unit of deploy/rollback/delete. Each `*Stack.java` class is one. |
| **Construct** | A reusable piece of a stack. `AgentImage`, `ToolLambda`, `TransactionSearch`, `ObservabilityDelivery` are constructs in this module. |
| **L1 construct** | A thin one-to-one wrapper over a raw CloudFormation resource type. Named `Cfn*` — e.g. `CfnRuntime`, `CfnMemory`, `CfnKnowledgeBase`. You set exactly the properties CloudFormation documents. |
| **L2 construct** | A curated, opinionated wrapper with sensible defaults and helper methods — e.g. `UserPool`, `Bucket`, `Function`, `Role`. AgentCore is new enough that most of it is only available as L1. |
| **synth** | "Synthesize": run the program, produce templates. Output lands in [`cdk.out/`](cdk.out) (gitignored). |
| **asset** | A local file, directory or Docker image that has to be uploaded before the template can reference it — container images, Lambda jars, knowledge-base seed data. |
| **bootstrap** | A one-off, per-account-per-region setup stack (`CDKToolkit`) providing the S3 bucket and ECR repository assets are uploaded to. Without it, nothing that has an asset can deploy. |
| **context** | Key/value input passed with `-c key=value`, readable anywhere in the tree. This app uses two: `application` and `nativeImage`. |
| **custom resource** | A Lambda that CloudFormation calls on create/update/delete, used to manage things CloudFormation has no resource type for. |
| **Aspect** | A visitor applied over the whole tree after construction. Used here to run cdk-nag security checks. |

Two things surprise people coming to a Java CDK app:

**The CDK CLI is a Node program, the app is Java.** `npm install -g aws-cdk` installs the CLI;
it then shells out to whatever `cdk.json` says. Here that is:

```json
{ "app": "mvn -e -q compile exec:java" }
```

So `cdk synth` runs Maven, which runs `CustomerSupportAssistantApp.main`, which builds the tree
and calls `app.synth()`. You never run `mvn` yourself to deploy.

**Nothing is real at synth time.** Values like `memory.getAttrMemoryId()` are *tokens* —
placeholders that render as `{"Fn::GetAtt": ...}` in the template and are only resolved by
CloudFormation during deployment. That is why you will see string concatenation building ARNs
rather than any attempt to inspect a value, and why `Json.ordered()` exists (see below).

---

## Module layout

```
cdk/
├── cdk.json                     # Tells the CDK CLI how to run the app + feature flags
├── pom.xml                      # CDK app dependencies (aws-cdk-lib, cdk-nag, Jackson, JUnit)
├── src/main/java/.../
│   ├── CustomerSupportAssistantApp.java   # main(): declares the 7 stacks and their order
│   ├── CustomerSupportAssistantStack.java # Cognito, Memory, guardrail, prompt,
│   │                                      #   shared execution role, supervisor runtime
│   ├── KnowledgeBaseStack.java            # S3 + S3 Vectors + 2 Bedrock knowledge bases
│   ├── PersonalizationAgentStack.java     # ─┐
│   ├── OrderManagementAgentStack.java     #  │ one stack per specialized agent:
│   ├── ProductRecommendationAgentStack.java# │ image, tool Lambdas, gateway, runtime
│   ├── TroubleshootingAgentStack.java     # ─┘
│   ├── BrowserAgentStack.java             # the exception: no gateway, no tools
│   ├── AgentStackProps.java               # the wiring every agent stack takes
│   ├── KnowledgeBaseStackProps.java
│   ├── AgentImage.java                    # DockerImageAsset for an agent (JVM vs native)
│   ├── ToolLambda.java                    # a gateway tool Lambda (jar vs native image)
│   ├── LambdaBundling.java                # runs Maven inside Docker to build Lambda jars
│   ├── GatewayProvider.java               # declares the gateway custom-resource Lambda
│   ├── AgentSystemPrompt.java             # a system prompt in Bedrock Prompt Management:
│   │                                      #   prompt, pinned version, read permission
│   ├── *SystemPrompt.java                 # the wording, one class per agent
│   ├── CustomerSupportGuardrail.java      # Bedrock guardrail + pinned version
│   ├── TransactionSearch.java             # account-wide observability prerequisite
│   ├── ObservabilityDelivery.java         # logs + spans delivery for Memory and Gateways
│   └── Json.java                          # ordered maps / JSON-as-string helpers
├── src/test/java/.../                     # template assertions (see Tests)
└── shared/gateway-provider/               # separate Maven module: the gateway custom
                                           #   resource provider Lambda (Java 25, shaded jar)
```

A note on `Json.ordered(...)`: `Map.of(...)` randomizes iteration order per JVM run, which would
reorder keys in the synthesized template on every synth and produce spurious diffs. Anything that
ends up in a template goes through `Json.ordered` or `Json.map` instead.

---

## The stacks

```mermaid
graph TD
    KB[KnowledgeBaseStack<br/>S3 · S3 Vectors · 2 KBs]
    MAIN[CustomerSupportAssistantStack<br/>Cognito · Memory · guardrail · prompt<br/>shared role · supervisor runtime]

    P[PersonalizationAgentStack]
    O[OrderManagementAgentStack]
    R[ProductRecommendationAgentStack]
    T[TroubleshootingAgentStack]
    B[BrowserAgentStack]

    MAIN --> P
    MAIN --> O
    MAIN --> R
    MAIN --> T
    MAIN --> B
    KB --> P
    KB --> T
```

### `CustomerSupportAssistantStack`

The shared foundation. Everything else imports from it.

| Resource | Detail |
|---|---|
| Cognito user pool | `customer-support-users`; sign-in by email, 12-char password policy, optional MFA, custom `customer_id` attribute |
| User pool client | Public client, SRP + password auth, authorization-code OAuth, 1-hour tokens |
| User pool domain | Hosted UI at `customer-support-<account>-<region>` |
| AgentCore Memory | `customer_support_memory`, 7-day event expiry, three strategies: fact extraction, preference learning, session summarization |
| Guardrail | Refund-and-payment-fraud denied topic + payment card number block + harmful-content filters + prompt-attack filter, with a pinned version |
| System prompt | The supervisor's instructions, deployed to Bedrock Prompt Management and pinned to a version — editable in the console without rebuilding a container |
| Execution role | **One role shared by all six agent runtimes and all five gateways.** See [Identity and IAM](#identity-and-iam) |
| Supervisor runtime | `CfnRuntime` named `customer_support_supervisor`, from a container image built out of `agents/supervisor-agent` |
| Transaction Search | Account-and-region-wide observability prerequisite |
| SSM parameters | The supervisor's workload name; the sub-agent runtime-id parameter *names* are defined here even though the agent stacks write the values |
| Alarms | Cognito sign-in failure rate and compromised-credential risk |

### `KnowledgeBaseStack`

Deployed first; the personalization and troubleshooting stacks read its knowledge base IDs.

- A KMS key, with a resource policy granting `indexing.s3vectors.amazonaws.com` decrypt access —
  S3 Vectors indexes asynchronously under its own service principal, not the caller's identity.
- Three buckets: personalization data, troubleshooting data, and server-access logs.
- One S3 Vectors bucket with two 1024-dimension cosine indexes.
- Two Bedrock knowledge bases (Titan Embed Text v2) backed by those indexes.
- `BucketDeployment` uploads the seed corpus from `../knowledge-base-data/`, then a custom
  resource starts an ingestion job for each data source.

Data sources are declared `dataDeletionPolicy: RETAIN` so teardown does not depend on the vector
store still being reachable — with the default, Bedrock tries to purge vectors from an index
CloudFormation may already have deleted, and the whole stack delete wedges.

### The agent stacks

Four of them follow one shape:

1. Build and push the agent's container image (`AgentImage`).
2. Build the gateway's tool Lambdas (`ToolLambda`), and allow the shared execution role to
   invoke them.
3. Create a role for the gateway custom-resource provider Lambda, and the provider itself.
4. Create the AgentCore Gateway through that provider, passing Lambda ARNs and tool schemas
   read off disk from the `gateways/` modules.
5. Wire gateway logs and spans into CloudWatch (`ObservabilityDelivery.forGateway`).
6. Create the `CfnRuntime` with a Cognito JWT authorizer, an `Authorization` header allowlist,
   and environment variables naming the gateway, memory, and guardrail.
7. Write the runtime ID to SSM so the supervisor can find it.

| Stack | Gateways | Tool Lambdas | Memory | Knowledge base |
|---|---|---|---|---|
| `PersonalizationAgentStack` | 1 | `customer-database`, `browsing-kb` | yes | PersonalizationKB |
| `OrderManagementAgentStack` | 1 (+ Cedar policy engine) | `orders`, `inventory` | no | no |
| `ProductRecommendationAgentStack` | 2 | `sponsored-products`, `organic-products` | no | no |
| `TroubleshootingAgentStack` | 1 | `kb-query` | yes | TroubleshootingKB |
| `BrowserAgentStack` | none | none | no | no |

`BrowserAgentStack` is the odd one out and the easiest to read first: its tools come from the
AWS-managed AgentCore Browser built-in (`aws.browser.v1`), so there is no gateway, no tool
Lambda, and no cdk-nag suppression — just an image and a runtime.

`OrderManagementAgentStack` is the most interesting: its gateway carries an **AgentCore Policy
engine** with two Cedar statements. Cedar is default-deny, so a baseline `permit` keeps normal
tool calls working, and a `forbid` blocks any tool called with a `product_name` matching
"apple watch". The reasoning — including why the casings are enumerated by hand — is in the
Javadoc on those constants.

---

## How the stacks are wired together

Three different mechanisms, chosen for three different reasons. This is the part most worth
understanding before changing anything.

**1. CloudFormation exports/imports — for values that exist at deploy time.**

`CustomerSupportAssistantStack` publishes named exports:

```java
CfnOutput.Builder.create(this, "MemoryId")
    .value(memory.getAttrMemoryId())
    .exportName("CustomerSupportAssistantStack-MemoryId")
    .build();
```

and the agent stacks consume them by name:

```java
.memoryId(Fn.importValue("CustomerSupportAssistantStack-MemoryId"))
```

An imported value locks the export: you cannot delete or change an exported output while another
stack imports it. That is a feature (it prevents breaking a consumer) and a trap (it can require
a two-pass deploy to undo).

**2. Direct object references — for the knowledge bases.**

`CustomerSupportAssistantApp` holds the `KnowledgeBaseStack` object and reads
`knowledgeBaseStack.getPersonalizationKnowledgeBase().getAttrKnowledgeBaseId()` straight out of
it. CDK notices the cross-stack reference and generates the export/import pair automatically,
plus the stack dependency. Less typing than option 1, but it only works within one app.

**3. SSM Parameter Store — for runtime IDs, and for the guardrail.**

The supervisor needs the sub-agents' runtime IDs, but the sub-agent stacks depend on the
supervisor's stack. Resolving that through exports would be circular. Instead:

- `CustomerSupportAssistantStack` defines the *parameter names*
  (`/CustomerSupportAssistantStack/<agent>/runtime-id`) and passes them into the supervisor's
  environment.
- Each agent stack *writes* its runtime ID to its parameter after deploying.
- The supervisor *reads* the parameter at runtime, not at deploy time.

The cycle is broken because the name is a compile-time constant while the value is looked up
later.

The guardrail's ID and version go the other way, from `CustomerSupportAssistantStack` to the agent
stacks, and are read at deploy time with `StringParameter.valueForStringParameter`. Every edit to
the guardrail replaces its version, which the export lock described above would refuse. Deploy
with `--all` after editing it: an agent stack left out keeps the previous version's ID, which the
edit has deleted.

Explicit `addDependency` calls at the foot of `main` guarantee ordering that CDK cannot infer
on its own.

---

## Prerequisites

| Tool | Version | Why |
|---|---|---|
| JDK | 17+ | The CDK app targets Java 17. (The gateway-provider Lambda and the tool Lambdas target Java 25 and are compiled inside Docker, so a 25 JDK on the host is not required.) |
| Apache Maven | 3.9+ | Runs the CDK app; also builds Lambda jars inside the bundling container |
| Node.js | 22.x | Required by the CDK CLI itself, not by this code |
| AWS CDK CLI | 2.220.0+ | `npm install -g aws-cdk` |
| AWS CLI | v2 | Credentials, and the deploy/check scripts |
| Docker | with buildx | **Mandatory.** Agent images, native tool Lambdas, and Maven-based Lambda bundling all run in containers. Needs ~8–16 GB free for `nativeImage=true` builds. |

Also required:

- **Bedrock model access** in the target region for Nova Pro and
  Titan Embed Text v2.
- **A region the Nova Pro EU profile supports.** The sub-agents and the supervisor all run on
  `eu.amazon.nova-pro-v1:0`, an EU cross-region inference profile, so requests can be processed
  in other EU regions but stay within the EU. Outside the EU, set a different model - see
  [Model selection](#model-selection). The deploy script defaults to `eu-west-1`.
- ARM64 container support — AgentCore Runtime requires `linux/arm64` images. Docker Desktop on
  Apple Silicon does this natively; on x86 hosts buildx emulates it, slowly.

---

## Deploying

### The scripted path

From the repository root:

```bash
./scripts/deploy-infrastructure.sh                                       # profile from AWS_PROFILE
./scripts/deploy-infrastructure.sh --profile my-profile --region eu-west-1   # explicit profile and region
NATIVE_IMAGE=true ./scripts/deploy-infrastructure.sh --profile my-profile    # GraalVM native builds
```

The script builds the app, bootstraps CDK if needed, runs `cdk deploy --all`, verifies that every
expected stack output exists, and writes `scripts/deployment-outputs.json` — which the test
client and the frontend both read.

Region precedence is the AWS CLI's own: the second argument, then `AWS_REGION`, then
`AWS_DEFAULT_REGION`, then the profile's configured region, then `eu-west-1`. The banner prints
which one it used — read it. Deploying to the wrong region is the single most common way to lose
half an hour here.

### The raw CDK path

From this directory:

```bash
cdk bootstrap                    # once per account+region
cdk list                         # the seven stack names
cdk synth                        # templates into cdk.out/, no AWS calls beyond credentials
cdk diff CustomerSupportAssistantStack
cdk deploy --all --require-approval never
cdk deploy PersonalizationAgentStack     # one stack, if its dependencies are already up
```

`cdk deploy --all` handles ordering and parallelizes independent stacks. Most of a cold first
deploy is spent building and pushing six ARM64 container images; the deploy script puts the
`nativeImage=true` build alone at roughly 30–60 minutes on top of that.

---

## Context flags

Context is CDK's input mechanism: `-c key=value` on the CLI, `tryGetContext` in the code.

| Flag | Default | Effect |
|---|---|---|
| `application` | `spring-ai-aws-agentcore-exemplar` | Value of the `application` tag applied to every resource in every stack, via `Tags.of(app)` in `main`. Use it to separate parallel deployments in cost reports. |
| `nativeImage` | `false` | Switches all six agents to `Dockerfile.native` (GraalVM) and all seven tool Lambdas from managed-runtime jars to native container images. Cold start drops sharply; the build takes far longer. |

```bash
cdk deploy --all -c application=my-demo -c nativeImage=true
```

Switching `nativeImage` changes each asset's hash, so images are rebuilt and pushed rather than
reused — intended, since the two images have nothing in common. Function *identity* is preserved
across the switch (same construct ID, same name, same role, same gateway target), because
`DockerImageFunction` is a `Function`, so the packaging changes in place.

## Model selection

The Bedrock model IDs are read from environment variables when the CDK app synthesizes, and
fall back to the defaults below when unset or blank. `BedrockModels` reads them.

| Variable | Default | Effect |
|---|---|---|
| `BEDROCK_AGENT_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model the five sub-agents invoke. Passed to each sub-agent runtime as `BEDROCK_MODEL_ID`. |
| `BEDROCK_SUPERVISOR_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model the supervisor invokes. Passed to its runtime as `BEDROCK_MODEL_ID`. |

```bash
export BEDROCK_AGENT_MODEL_ID=eu.amazon.nova-pro-v1:0
export BEDROCK_SUPERVISOR_MODEL_ID=eu.amazon.nova-pro-v1:0
./scripts/deploy-infrastructure.sh
```

To run every agent on one model, `--model` sets both:

```bash
./scripts/deploy-infrastructure.sh --profile my-profile --model eu.amazon.nova-pro-v1:0
```

The values are baked into the templates, so give the same ones on every deploy: a deploy
without them reverts to the defaults.

Each agent's `application.yaml` reads `BEDROCK_MODEL_ID` too, so a container run outside the
stack can be pointed at a model the same way.

`cdk.json` also carries a long list of `@aws-cdk/...` **feature flags**. Those are CDK's own
opt-ins to non-backwards-compatible behaviour improvements; they are set once when a project is
created and should be left alone unless you are deliberately migrating.

---

## What gets built at deploy time

There is no separate build step. `cdk deploy` produces every artifact:

| Artifact | Built by | How |
|---|---|---|
| Six agent container images | `AgentImage` → `DockerImageAsset` | Multi-stage Dockerfile in each `agents/*` module runs Maven inside the build stage. `linux/arm64`. `ignoreMode(DOCKER)` on the supervisor makes the asset hash honour `.dockerignore`, so a stale local `target/` does not change the image tag. |
| Seven tool Lambda jars | `ToolLambda` → `LambdaBundling.maven` | Maven runs inside the SAM Java 25 build image, with `~/.m2` mounted so repeat synths are fast. |
| Seven native tool Lambda images | `ToolLambda` (native mode) | One parameterized `gateways/Dockerfile.native`, given `LAMBDA_MODULE`. All seven share a build context, so each image excludes the six modules it does not build — otherwise one edit would trigger seven native compilations. |
| Gateway provider jar | `GatewayProvider` | Same Maven-in-Docker bundling, over `shared/gateway-provider`. |
| Knowledge base seed data | `BucketDeployment` | Zipped and uploaded from `../knowledge-base-data/`. |

All of these land in the bootstrap bucket/ECR repository first, which is why `cdk bootstrap` is a
hard prerequisite.

`shared/gateway-provider` is referenced by *path*, not by Maven dependency
(`ASSET_DIR = "shared/gateway-provider"`, resolved relative to the directory the CDK app runs
from). Moving either module breaks the asset with no compile error.

---

## Custom resources, and why there are so many

CloudFormation only knows the resource types AWS has published for it. AgentCore Gateway,
knowledge base ingestion, and CloudWatch Transaction Search have no resource type
(or none that covers what is needed), so each is driven by a Lambda that CloudFormation calls on
create, update and delete.

Two flavours are used here.

### `AwsCustomResource` — a single SDK call

CDK's built-in helper: you name a service, an action and parameters, and it generates a shared
Lambda that makes the call. Used for:

- **`TransactionSearch`** — a CloudWatch Logs resource policy plus two X-Ray calls.
- **Knowledge base ingestion** — `StartIngestionJob` per data source, on create.

Two details in these are worth reading before writing another one:

- **`TransactionSearch` has no `onDelete`.** It configures account-and-region-wide state. Undoing
  it on `cdk destroy` would break every other agent, APM workload and Application Signals
  dashboard in the account. Tearing this stack down leaves Transaction Search enabled — deliberate,
  not an oversight.
- **`TransactionSearch` grants all three IAM actions on the first resource** rather than letting
  each call derive its own policy. IAM is eventually consistent, and a per-call grant created
  seconds before its call has been observed to lose the race and deny a deploy.

### `shared/gateway-provider` — a purpose-written Java Lambda

Creating an AgentCore Gateway is not one call: it is a gateway, a policy engine, N Lambda targets
with tool schemas, and polling for each to become ready. That is a handler, not an SDK one-liner.

One module serves every agent stack — name, role, authorizer, policies and targets all arrive as
resource properties. Its contract, spelled out in the handler's Javadoc:

- **Create** returns the gateway ID as the `PhysicalResourceId`.
- **Update** returns the *same* `PhysicalResourceId` (a different one tells CloudFormation the
  resource was replaced), and always re-sends `policyEngineConfiguration` — `UpdateGateway`
  replaces rather than merges, so omitting it silently detaches the policy engine.
- **Delete** always aims to return SUCCESS, so a half-deleted gateway cannot wedge stack deletion.
- The policy engine is made ACTIVE **before** the gateway is created or updated. Cedar is
  default-deny; a gateway attached to an engine that has not caught up refuses every caller.

It uses the Apache HTTP client rather than the smaller URL-connection client, because
`UpdatePolicy`/`UpdatePolicyEngine` are `PATCH` operations and `HttpURLConnection` rejects PATCH
outright.

---

## The fingerprint pattern

Two resources here are **immutable snapshots**: a guardrail version and the prompt versions.
CloudFormation replaces a resource only when that resource's own properties change
— so editing the guardrail's policy, or the prompt's text, would leave the deployed runtimes
pinned to a stale version.

The fix, used identically in `CustomerSupportGuardrail` and
`AgentSystemPrompt`: hash the configuration and fold the digest into a property of the version
resource (its description).

```java
private static String fingerprint(final String template) {
  byte[] digest = MessageDigest.getInstance("SHA-256")
      .digest(template.getBytes(StandardCharsets.UTF_8));
  return HexFormat.of().formatHex(digest).substring(0, 12);
}
```

Only the *values* are hashed, so reformatting the surrounding Java leaves the deployed resource
untouched, while a real edit mints a new version that the runtimes pick up on the next deploy.

---

## Identity and IAM

**One execution role serves all six agent runtimes and all five gateways.** It is declared in
`CustomerSupportAssistantStack` and exported as
`CustomerSupportAssistantStack-AgentExecutionRoleArn`. Its inline policies:

| Policy | Grants |
|---|---|
| `BedrockAccess` | `InvokeModel`, `InvokeModelWithResponseStream` on foundation models and inference profiles |
| `GuardrailAccess` | `ApplyGuardrail`, scoped to this stack's guardrail |
| `PromptManagementAccess` | `GetPrompt` on the supervisor prompt and its versions. Each agent stack attaches the same grant for its own prompt, through `AgentSystemPrompt.grantRead` |
| `AgentCoreMemoryAccess` | Memory data plane (events, records, retrieval) plus `GetMemory`, which the supervisor reads at startup to discover strategies |
| `AgentCoreWorkloadIdentityAccess` | Workload access tokens, and `InvokeAgentRuntime` on `cust_support_*` runtimes only |
| `AgentCorePolicyEngineAccess` | `GetPolicyEngine`, `AuthorizeAction`, `PartiallyAuthorizeActions` — all three needed; only the first shows up at deploy time, so granting the read alone deploys cleanly and then denies every tool call |
| `AgentCoreBrowserAccess` | Browser session lifecycle plus the CDP WebSocket connect |
| `CloudWatchLogs` | Log group/stream writes, plus `PutResourcePolicy` for per-agent span log groups |
| `CognitoAccess` | `AdminGetUser` on the user pool |
| `ECRAccess` | Pulling the agent images |
| `SSMParameterAccess` | Reading this stack's parameter tree |

The comments on these are unusually dense, and worth reading: several encode failures that
present as something other than what they are. The clearest example is
`AgentCoreBrowserAccess`, which lists two resources because the built-in browser lives in an
AWS-owned account (`arn:aws:bedrock-agentcore:<region>:aws:browser/aws.browser.v1`) that no
account-scoped wildcard can match — and the resulting denial reads as a missing *action*, not a
resource mismatch.

**Every runtime authenticates callers with a Cognito JWT.** Each `CfnRuntime` carries a
`customJwtAuthorizer` pointing at the pool's OIDC discovery URL and allowing only this app's
client ID.

**Every runtime also allowlists the `Authorization` header:**

```java
.requestHeaderConfiguration(CfnRuntime.RequestHeaderConfigurationProperty.builder()
    .requestHeaderAllowlist(List.of("Authorization"))
    .build())
```

The JWT authorizer consumes the inbound header, so without this the container never sees it — and
the supervisor's sub-agent tools have no bearer token to forward, failing to authenticate as the
customer. It is declared in the template rather than patched after deploy, so a redeploy cannot
undo it.

---

## Observability

Three pieces have to line up before a trace is readable in the GenAI Observability console:

1. **`TransactionSearch`** — account-wide. Without it, spans are exported and stored but never
   indexed into traces, and AgentCore refuses to deliver spans to per-agent log groups. Indexing
   is set to 100% sampling, which is right for a demo and expensive for production traffic —
   lower `INDEXED_SAMPLING_PERCENTAGE` if you adapt this.
2. **`ObservabilityDelivery`** — AgentCore Runtime creates its own log group, but **Memory and
   Gateway resources do not**: they emit application logs and service spans that are discarded
   unless a delivery is configured. Each gets two chains (logs → CloudWatch log group, traces →
   X-Ray), because a delivery source carries exactly one log type. Without these, a trace shows
   the model call with an unexplained gap where the tool call or the memory retrieval happened.
3. **Runtime environment variables** — `AGENT_OBSERVABILITY_ENABLED` and
   `UNIFIED_TRACES_DESTINATION_ENABLED` on every runtime. The second keeps each agent's spans in
   its own log group beside its logs. It must be a literal `"true"`: the log group name contains
   the runtime ID, and referencing an attribute of a runtime from its own properties is a circular
   reference CloudFormation rejects.

AgentCore injects the OTLP endpoint and CloudWatch routing headers into the container itself;
each agent's `application.yaml` maps them onto Spring Boot's OpenTelemetry properties. Only the
settings AgentCore cannot infer are set in the stacks.

---

## cdk-nag

`main` applies the AwsSolutions rule pack across the whole app:

```java
Aspects.of(app).add(AwsSolutionsChecks.Builder.create().verbose(true).build());
```

Every synth checks all seven stacks against those rules and writes a report per stack to
`cdk.out/AwsSolutions-<StackName>-NagReport.csv`. An unsuppressed error **fails the synth**, so
this is a gate rather than advice.

Suppressions are added with `NagSuppressions.addResourceSuppressionsByPath`, and the convention
in this codebase is that every one carries a specific `appliesTo` (a named action or resource
pattern, never a blanket rule ID) and a reason explaining why the wildcard is unavoidable. They
fall into four groups: CDK's own deployment infrastructure, standard AWS service patterns,
demo-only relaxations (e.g. Cognito advanced security), and genuinely unscopable APIs — a policy
engine ID that does not exist until the custom resource creates it, or `ecr:GetAuthorizationToken`,
which AWS defines as requiring `*`.

When you add a resource and the synth fails, the fix is usually to scope the permission, not to
add a suppression.

---

## Stack outputs

Every stack publishes outputs; the ones with `exportName` are consumed by other stacks or by the
deploy script.

| Stack | Notable outputs |
|---|---|
| `CustomerSupportAssistantStack` | `SupervisorAgentRuntimeArn`, `SupervisorAgentRuntimeId`, `UserPoolId`, `UserPoolClientId`, `UserPoolArn`, `OIDCDiscoveryUrl`, `UserPoolDomainUrl`, `CognitoLoginUrl`, `MemoryId`, `MemoryArn`, `SupervisorModelId`, `AgentModelId`, `GuardrailId`, `GuardrailVersion`, `AgentExecutionRoleArn`, the four `*RuntimeIdParameterName`s |
| `KnowledgeBaseStack` | `PersonalizationKnowledgeBaseId`, `TroubleshootingKnowledgeBaseId`, the two data bucket names, `VectorBucketName` |
| Each agent stack | `<Agent>AgentRuntimeArn`, `<Agent>AgentRuntimeId`, `<Agent>AgentImageUri`, `GatewayId`, and each tool Lambda ARN |

Read them at any time with:

```bash
aws cloudformation describe-stacks \
  --stack-name CustomerSupportAssistantStack \
  --query 'Stacks[0].Outputs' --output table
```

The deploy script collects the important ones into `scripts/deployment-outputs.json`, which the
test client and the frontend read.

---

## Tests

```bash
mvn test                    # from this directory
```

Four suites. No AWS calls, no credentials.

- **`BedrockModelsTest`** — how a model ID is read from the environment, and the defaults.
- **`CustomerSupportGuardrailTest`** — what the guardrail denies, that it fits Bedrock's limits, and
  that its version follows its configuration.
- **`SupervisorSystemPromptTest`** — synthesizes a stack in memory with
  `software.amazon.awscdk.assertions.Template` and keeps the deployed prompt text honest, including the
  `{{customer}}` variable, which is a contract shared with `BedrockSystemPromptTemplate` in the
  supervisor agent.
- **`SpecialistSystemPromptsTest`** — the same for the five specialists' prompts: the wording each agent
  depends on, the `{{customer}}` variable where the agent fills it in, and a read grant scoped to
  that one prompt.

The gateway provider Lambda has its own suite:

```bash
mvn -f shared/gateway-provider/pom.xml test
```

covering the create/update/delete lifecycle, policy handling, tool schema parsing, and the
`PATCH`-capable HTTP client choice.

---

## Teardown

```bash
./scripts/cleanup-infrastructure.sh          # ordered destroy
# or
cdk destroy --all
```

Deliberately left behind:

- **Transaction Search** stays enabled — it is account-wide state (see above). The
  shared `aws/spans` and `/aws/application-signals/data` log groups it writes to stay too.
- **Knowledge base data sources** are `RETAIN`, so vectors are not purged during delete.
- **ECR images** pushed by the CDK bootstrap asset repository, and the bootstrap stack itself.

Buckets, log groups, the KMS key and the Cognito pool all carry `RemovalPolicy.DESTROY` — this is
demo infrastructure, and a redeploy of the same stack would otherwise fail on names that already
exist. That also means **deleting a stack deletes its data**.

Lambda and AgentCore Runtime would normally create their own log groups, which no stack owns and
`cdk destroy` leaves behind. `LogGroupCleanup` closes that gap: every Lambda writes to a log group
its stack declares, and a custom resource per runtime deletes the
`/aws/bedrock-agentcore/runtimes/<runtime-id>-*` groups once the runtime itself is gone.

---

## Troubleshooting

**Stacks deployed, but nothing can find them.** Almost always a region mismatch. Check the banner
the deploy script prints, and pass the region explicitly:
`./scripts/deploy-infrastructure.sh --profile my-profile --region eu-west-1`.

**`ROLLBACK_FAILED`, and the stack cannot be deleted or updated.** A custom resource's delete
failed during rollback. `aws cloudformation delete-stack` is the way out; if a resource is stuck
`CREATING`, wait for it to settle first — a resource still being created cannot be deleted.

**`AccessDeniedException` naming an action you have already granted.** Check the *resource* in the
message, not the action. Two documented cases in this codebase produce exactly this shape: an
AgentCore identifier the caller does not own reads as a missing IAM action, and a cross-region
inference profile authorizes against whichever member region it resolves to, not the region the
call was made from.

**`cdk deploy` fails immediately with a bootstrap error.** Run `cdk bootstrap` for the account and
region. If it was bootstrapped long ago, the version may be too old — the deploy script checks
`BootstrapVersion` and re-bootstraps.

**Docker build failures, or an image that will not start.** Confirm Docker is running, that buildx
is available, and that you have headroom — the native path needs 8–16 GB. On x86 hosts the
`linux/arm64` builds run under emulation and are slow but should still succeed.

**The synth fails with cdk-nag errors.** Read `cdk.out/AwsSolutions-<Stack>-NagReport.csv`. Scope
the offending permission if you can; add a targeted suppression with an `appliesTo` and a reason
if you genuinely cannot.

**A gateway deploys but every tool call is denied.** The Order Management gateway has a Cedar
policy engine attached, and Cedar is default-deny. The baseline `permit` statement in
`OrderManagementAgentStack` is load-bearing — removing it blocks every call, not just the one the
`forbid` targets.

---

## Related reading

- [Root README](../README.md) — the guidance as a whole, architecture, and cost
- [`../agents/`](../agents) — the Spring AI agents whose images this module builds
- [`../gateways/`](../gateways) — the tool Lambdas and tool schemas the gateways expose
- [`../frontend/README.md`](../frontend/README.md) — the web console that talks to the supervisor
- [AWS CDK Developer Guide](https://docs.aws.amazon.com/cdk/v2/guide/home.html)
- [Amazon Bedrock AgentCore Developer Guide](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/what-is-bedrock-agentcore.html)
