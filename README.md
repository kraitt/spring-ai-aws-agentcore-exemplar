# Spring AI on Amazon Bedrock AgentCore Exemplar

This repository is inspired by the following repositories:
- [AWS Guidance for multi-agent orchestration using Amazon Bedrock Agentcore](https://github.com/aws-solutions-library-samples/guidance-for-multi-agent-orchestration-using-bedrock-agentcore-on-aws)
- [Spring AI on AWS Bedrock Agentcore](https://github.com/spring-ai-community/spring-ai-agentcore)

The implementation is largely AI engineered comprised of the following:

A working multi-agent system on **Amazon Bedrock AgentCore**, written in Java with **Spring AI** and
deployed by **AWS CDK**. One supervisor agent talks to the customer and calls five specialist agents as
tools; each specialist agent runs in its own AgentCore Runtime, leveraging AgentCore gateway to invoke tools.

There is no orchestration code anywhere in this repository. The supervisor attaches the five
specialists to a Bedrock Converse call as Spring AI `@Tool` methods and the *model* decides which one
to reach for — so "multi-agent collaboration" here is a tool call that happens to cross a runtime
boundary, carrying the customer's own bearer token with it.

## Prerequisites

| | Version | Why                                                                                                                                                                                                                               |
| --- | --- |-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **JDK** | 25 | Required to compile the agents, gateways, lambdas                                                                                                                                                                              |
| **Maven** | 3.9+ | Main build tool for all java based projects                                                                                                                                                                                |
| **Node.js** | 22+ | Required by the AWS CDK CLI itself — not by the frontend, which runs on Bun                                                                                                                                               |
| **Bun** | 1.3+ | The frontend's entire toolchain — package manager, runtime, bundler and test runner. The Maven build downloads its own private copy (v1.3.14) into `frontend/ui/bun`, so a local install is only needed to run `bun` by hand |
| **AWS CDK CLI** | matching `aws-cdk-lib` 2.232.1 | `npm install -g aws-cdk`. Bootstrap v21+                                                                                                                                                   |
| **AWS CLI** | v2 |                                                                                                                                                                                                                            |
| **Docker** | 8 GB+ free | Agent images are built for **ARM64**. Native images need 8–16 GB                                                                                                                                                    |

**AWS account.** You need permissions to create AgentCore resources (runtimes, gateways, memory,
browser), Bedrock Knowledge Bases, Cognito, Lambda, S3, S3 Vectors, KMS, CloudWatch and IAM — and
**model access enabled** for `amazon.titan-embed-text-v2:0` and `eu.amazon.nova-pro-v1:0`.
Those are the defaults: each model is read from an environment
variable at deploy time (`BEDROCK_AGENT_MODEL_ID`, `BEDROCK_SUPERVISOR_MODEL_ID`,
`BEDROCK_EMBEDDING_MODEL_ID`), so enable access for whichever
models you set instead — see
[Model selection](cdk/README.md#model-selection).

**Region.** The deployment defaults to `eu-west-1`. Nova Pro is reached through its EU cross-region
inference profile, so deploy to an EU region, or set a different model. Model requests stay within the EU.

## Quickstart
```bash
git clone <this-repo> && cd spring-ai-aws-agentcore-exemplar

# set environment variables. `deploy-infrastructure.sh` needs a profile from either 
# AWS_PROFILE or its --profile flag, and the flag wins when both are set.

export AWS_REGION=eu-west-1
export AWS_PROFILE=default

# Optional: The bedrock models to use. Defaults to the one specified below
export BEDROCK_AGENT_MODEL_ID=eu.amazon.nova-pro-v1:0
export BEDROCK_SUPERVISOR_MODEL_ID=eu.amazon.nova-pro-v1:0
export BEDROCK_EMBEDDING_MODEL_ID=amazon.titan-embed-text-v2:0

# flag to indicate whether to use GraalVM native images. Defaults to false
export NATIVE_IMAGE=true

# 1. Deploy everything. ~25-30 min cold on x86, ~15-20 on ARM. .  
# The --profile flag specifies the AWS profile to use. 
# Optional if above AWS_PROFILE environment variable is set
#
# The --region flag specifies the AWS region to use to use. 
# Optional if above AWS_REGION environment variable is set
# 
# The --tag flag specifies the tag which will be set on every AWS resource created 
# with this script. It will default to 'spring-ai-aws-agentcore-exemplar' if not specified
#
# The --model flag specifies the Bedrock model all six agents use. Optional: it overrides
# BEDROCK_AGENT_MODEL_ID and BEDROCK_SUPERVISOR_MODEL_ID above. Pass it on every deploy
#
# After deploy-infrastructure.sh finishes it will produce the following file with key output 
# from the deployment - scripts/deployment-output.json
#
# Make sure to have the docker daemon running on your machine.
./scripts/deploy-infrastructure.sh --profile <PROFILE> --region <REGION> --tag <TAG_NAME> --model <MODEL_ID>

# 2. After step 1 completes build the client.jar that the scripts in scripts directory rely on 
# to run. 
# Without the client jar, every script in scripts directory except for `deploy-` and `cleanup-` 
# won't run successfully.
mvn -f client/pom.xml package

# 3. Seed the test customers and harvest the deployed stacks into a config file.
./scripts/setup-users.sh --password '<PASSWORD>'
# The result of running this script will be written to following files:
# - ./scripts/test-users-config-[region].json (lists all the test users and passwords created)
# - ./scripts/test-config.json - contains configuration data used by the client application
```

Once deployment, setup of test users and building the test client application completes, 
run the following scripts to test the deployment to confirm everything is set up correctly

```bash
./scripts/check-infrastructure.sh
./scripts/check-subagents.sh
./scripts/check-supervisor-delegation.sh
./scripts/check-supervisor.sh
```
Build and test the frontend.
```bash
cd frontend
mvn clean package -U
mvn spring-boot:run

cd frontend/ui
bun install
bun run dev
```

navigate to http://localhost:5173

![`recording.gif`](recording.gif)

Redeployed? `./scripts/setup-users.sh --config-only` refreshes the runtime ARNs and Cognito ids from
the current outputs while keeping the users — the password is the one thing AWS cannot be asked for
again.

Once done with the deployment you can tear down all AWS resources through:
```bash
./scripts/cleanup-infrastructure.sh
```

## What it demonstrates

| AgentCore capability  | Where it shows up                                                                                            |
|-----------------------|--------------------------------------------------------------------------------------------------------------|
| **Runtime**           | Six Spring Boot containers, one `CfnRuntime` each, session-isolated, JWT-authorized at the door              |
| **Gateway**           | Five gateways turn seven Lambda functions into sixteen MCP tools, created as CloudFormation custom resources |
| **Short Term memory** | For short term memory across sessions                                                                        |
| **Long Term Memory**  | Three long-term memory strategies — fact extraction, preference learning, session summarization              |
| **Identity**          | A Cognito user pool; the same JWT is validated at every boundary and forwarded down the whole chain          |
| **Observability**     | OpenTelemetry spans and logs delivered into CloudWatch GenAI Observability, plus Transaction Search          |
| **Agent Browser**     | The browser agent drives a managed `aws.browser.v1` session — no browser to run or patch                     |
| **Policy**            | The order-management gateway carries a Cedar policy engine in `ENFORCE` mode                                 |


| Bedrock capability         | Where it shows up                                                                                                     |
|----------------------------|-----------------------------------------------------------------------------------------------------------------------|
| **Foundation Model**       | All agents interact with Foundation Model through Amazon Bedrock                                                      |
| **Cross-Region Inference** | Chat models default to the EU cross-region inference profile for Nova Pro                                              |
| **Guardrails**             | Each Agent interaction with Foundation Model is governed by a Custom Guardrail                                        |
| **Prompt Management**      | Every agent's system prompt is a versioned Prompt Management template, read once at startup                            |
| **Knowledge Bases**        | There are two Bedrock Knowledge Bases configured. One for the Personalization Agent and one for Troubleshooting agent |

## What it doesn't demonstrate
- AgentCore Harness
- AgentCore Registry
- AgentCore Code Interpreter
- AgentCore Knowledge Bases

## Architecture

```mermaid
flowchart LR
    UI["React console<br/><code>frontend/ui</code>"]
    CLI["CLI harness<br/><code>client/</code>"]
    BFF["Spring backend-for-frontend<br/><code>frontend/</code> · same origin<br/>relays the SSE stream"]
    COG["Amazon Cognito user pool<br/>JWT · <code>custom:customer_id</code>"]

    UI -->|"/api/* · cookie"| BFF
    BFF -.->|"sign-in · GetUser"| COG
    CLI -.-> COG

    BFF ==>|"POST /invocations<br/>Bearer JWT · SSE back"| SUP
    CLI ==> SUP

    SUP["<b>supervisor-agent</b><br/>AgentCore Runtime<br/>five Spring AI @Tool methods<br/>no orchestration code"]

    subgraph PLANE["Model and memory plane"]
        MODEL["Amazon Nova Pro"]
        GUARD["Bedrock Guardrails<br/>every prompt <i>and</i> answer"]
        PROMPT["Bedrock Prompt Management<br/>one system prompt per agent"]
        MEM[("AgentCore Memory<br/>short term + facts ·<br/>preferences · summaries")]
    end

    SUP <-->|"ConverseStream<br/>five tools attached"| MODEL
    SUP --> GUARD
    SUP -.->|"GetPrompt at startup"| PROMPT
    SUP <-->|"replay · retrieve · write back"| MEM
    BFF -.->|"memory panel, read only"| MEM

    subgraph SPECS["Five specialist runtimes · same JWT forwarded"]
        PERS["personalization"]
        PROD["product-recommendation"]
        ORD["order-management"]
        TRB["troubleshooting"]
        BRW["browser"]
    end

    SUP ==>|"InvokeAgentRuntime<br/>session id + suffix"| PERS
    SUP ==> PROD
    SUP ==> ORD
    SUP ==> TRB
    SUP ==> BRW

    subgraph GWS["AgentCore Gateways · 16 MCP tools"]
        G2["personalization-gw"]
        G3["sponsored-products-gw<br/>organic-products-gw"]
        G1["order-management-gw<br/>Cedar policy · ENFORCE"]
        G4["troubleshooting-gw"]
    end

    PERS ==>|"MCP · customer's token"| G2
    PROD ==>|"two sessions"| G3
    ORD ==> G1
    TRB ==> G4
    BRW ==>|"signed CDP"| BR["AgentCore Browser<br/><code>aws.browser.v1</code>"]

    subgraph LAMBDAS["Tool Lambdas · seven functions"]
        L2["customer-database λ<br/>browsing-kb λ"]
        L3["sponsored λ<br/>organic λ"]
        L1["orders λ<br/>inventory λ"]
        L4["kb-query λ"]
    end

    G2 --> L2
    G3 --> L3
    G1 --> L1
    G4 --> L4

    L2 --> KB1[("PersonalizationKB<br/>Titan Embed v2 · S3 Vectors")]
    L4 --> KB2[("TroubleshootingKB<br/>Titan Embed v2 · S3 Vectors")]

    OBS["CloudWatch GenAI Observability<br/>OTel spans + logs · Transaction Search<br/>runtimes log themselves; gateways and<br/>memory need an explicit delivery"]
    SUP -.-> OBS
    GWS -.-> OBS

    classDef client fill:#eef4ff,stroke:#3b6fd4,color:#14213d
    classDef identity fill:#fdf0e3,stroke:#d98324,color:#3d2409
    classDef agent fill:#e8f5ec,stroke:#2f8f4e,color:#0f2e1b
    classDef managed fill:#f3ecfa,stroke:#7b4bb7,color:#241238
    classDef data fill:#fef7e0,stroke:#c9a227,color:#3d3208
    classDef ops fill:#f1f1f4,stroke:#6b6b76,color:#1f1f24

    class UI,CLI,BFF client
    class COG identity
    class SUP,ORD,PERS,PROD,TRB,BRW agent
    class MODEL,GUARD,PROMPT,G1,G2,G3,G4,BR,MEM managed
    class L1,L2,L3,L4,KB1,KB2 data
    class OBS ops
```

Everything in that picture is deployed by the CDK app in [`cdk/`](cdk/README.md)
as seven CloudFormation stacks: one shared foundation (Cognito, Memory, guardrail, prompt,
the single execution role, and the supervisor runtime), one knowledge-base stack, and one stack per
specialist agent carrying its own image, gateway, and Lambdas.

**Identity all the way down.** The customer signs in to Cognito and gets a JWT. That token is
validated by the supervisor's runtime, forwarded unchanged to each specialist's runtime, validated
again, and then presented to the specialist's Gateway when it opens its MCP session. The
`customer_id` used for Memory and Knowledge Base queries is read from the Cognito user and passed
programmatically — never inferred by a model.

## The six agents

| Agent | Supervisor's tool | Answers | Gets its data from |
| --- | --- | --- | --- |
| [**supervisor**](agents/supervisor-agent/README.md) | — (it *is* the caller) | everything, by delegating | the five below |
| [**order-management**](agents/order-management-agent/README.md) | `findOrderDetails` | order tracking, returns, inventory | one gateway → 2 Lambdas, 4 MCP tools |
| [**personalization**](agents/personalization-agent/README.md) | `findCustomerPreferences` | demographics, preferences, browsing behaviour | one gateway → 2 Lambdas, 3 MCP tools |
| [**product-recommendation**](agents/product-recommendation-agent/README.md) | `findProductRecommendations` | product picks, blending paid and organic | **two** gateways → 2 Lambdas, 6 MCP tools |
| [**troubleshooting**](agents/troubleshooting-agent/README.md) | `findTroubleshootingGuidance` | product problems, FAQs, warranty | one gateway → 1 Lambda → a Knowledge Base |
| [**browser**](agents/browser-agent/README.md) | `captureWebPage` | what a web page looks like | an AgentCore Browser session — no gateway at all |

Each agent's README is the authoritative account of that agent — its capability table, its IAM, its
invocation contract, and the things that will bite you.

## Repository layout

One Maven reactor, eighteen modules. `mvn` at the root builds and tests everything.

| Path                                                    | What lives there |
|---------------------------------------------------------| --- |
| [`agents/`](agents/README.md)                           | Six Spring Boot applications, one per AgentCore Runtime, each packaged as a container image |
| [`gateways/`](gateways/README.md)                       | The seven tool Lambdas the Gateways expose as MCP tools, and the JSON schemas that describe them to a model |
| [`cdk/`](cdk/README.md)                                 | The CDK app — seven CloudFormation stacks, 150+ resources. Also hosts the shared Gateway custom-resource provider |
| [`client/`](client/README.md)                           | A CLI harness that signs in as a real Cognito customer and exercises the **deployed** system. 25 modes, one per flag |
| [`frontend/`](frontend/README.md)                       | A Spring backend-for-frontend plus a React console bundled by Bun, built into a single boot jar |
| [`knowledge-base-data/`](knowledge-base-data/README.md) | The seed corpus for both Knowledge Bases — browsing history per customer, and troubleshooting FAQs |
| [`scripts/`](scripts/README.md)                         | Deploy, seed users, check, inspect logs, tear down |

The root `pom.xml` is an aggregator only. It declares no `dependencyManagement`, no properties and no
build configuration, and no module names it as a parent — every module is built twice, once here in
the reactor and again in isolation at deploy time (inside a Docker build context, or inside the SAM
build image), where nothing above the module directory exists. Shared settings are duplicated in the
modules on purpose. The reasoning is spelled out in the root pom's `<description>`.

## Cost

This deployment is not free to leave running. The recurring charges are dominated by Bedrock
Guardrails (evaluated on both the prompt and the answer, in every agent), AgentCore Memory
retrievals, AgentCore Runtime active time across six runtimes, and model invocations. Embedding the
knowledge base corpus is a one-off charge per deployment.

Rates vary by region and the numbers move, so check the current
[Bedrock](https://aws.amazon.com/bedrock/pricing/) and
[AgentCore](https://aws.amazon.com/bedrock/agentcore/pricing/) pricing pages against your own
expected traffic, and consider an [AWS Budget](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html)
before deploying. `./scripts/cleanup-infrastructure.sh` is the off switch.

## Where to read next

Each subdirectory README is written to be read on its own and is the authoritative account of its
part of the system:

- [`cdk/README.md`](cdk/README.md) — the stacks, how they are wired, custom
  resources, the fingerprint pattern, IAM, cdk-nag, teardown. Start here if you are new to CDK; it
  opens with the vocabulary.
- [`agents/README.md`](agents/README.md) — how the six runtimes fit together, and one request traced
  all the way down.
- [`gateways/README.md`](gateways/README.md) — what every Lambda target does the same way, and where
  they disagree with each other.
- [`client/README.md`](client/README.md) — all 25 modes of the test harness.
- [`frontend/README.md`](frontend/README.md) — the streaming contract, and why there is a server at all.
- [`scripts/README.md`](scripts/README.md) — every flag of every script.
- [`knowledge-base-data/README.md`](knowledge-base-data/README.md) — the corpus, and how tenant
  scoping actually works.
