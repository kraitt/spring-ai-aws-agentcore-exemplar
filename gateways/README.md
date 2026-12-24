# Gateways

Four directories, **five** deployed AgentCore Gateways, seven Lambda functions, sixteen MCP tools.
This is where the specialist agents' tools actually live.

**No gateway is declared here.** An AgentCore Gateway is a CloudFormation custom resource created by
each *agent's* stack through the shared provider in
[`cdk/shared/gateway-provider`](../cdk/shared/gateway-provider-lambda) — the gateway
name, its Cognito authorizer, its role and its targets are all resource properties passed from the
stack. What this tree holds is only what a gateway points at: Java functions, and the JSON that
describes them to a model.

| Directory | Deployed as | Targets → tools | Talks to |
| --- | --- | --- | --- |
| [**order-management-gateway**](order-management-gateway/README.md) | `order-management-gateway-*`, **+ Cedar policy engine** | `orders`, `inventory` → 4 | in-memory demo data |
| [**personalization-gateway**](personalization-gateway/README.md) | `personalization-gateway-*` | `customer-database`, `browsing-kb` → 3 | demo data **and** a Knowledge Base |
| [**product-recommendation-gateway**](product-recommendation-gateway/README.md) | `sponsored-products-gw` **and** `organic-products-gw` | one target each → 6 | in-memory demo data |
| [**troubleshooting-gateway**](troubleshooting-gateway/README.md) | `troubleshooting-gateway-*` | `kb-query` → 3 | a Knowledge Base |
| [**shared/lambda-native-runtime**](shared/lambda-native-runtime/README.md) | nothing, by default | — | — (it *is* the runtime) |

Each gateway's README is the authoritative account of that gateway: its tool table, its data, its
schemas, and the things that will bite you. This page is only about how they fit together and where
they disagree with each other.

Two entries need a caveat read off the table. **`product-recommendation-gateway` is singular in the
directory name and plural in the deployment** — paid and organic placements sit behind separate
gateways with one target apiece, so they stay independently deployable, and the agent above opens
two MCP sessions per invocation. And **`shared/` is not a gateway at all**: it is the Lambda Runtime
API loop a *natively compiled* target needs, which nothing ships unless you pass
`-c nativeImage=true`.

## How they fit together

```mermaid
flowchart LR
    subgraph AGENTS["agents/ · one specialist per gateway"]
        A1["order-management"]
        A2["personalization"]
        A3["product-recommendation"]
        A4["troubleshooting"]
    end

    subgraph GWS["AgentCore Gateways · created by the agent stacks, not declared here"]
        G1["order-management-gateway<br/>+ Cedar · ENFORCE"]
        G2["personalization-gateway"]
        G3a["sponsored-products-gw"]
        G3b["organic-products-gw"]
        G4["troubleshooting-gateway"]
    end

    subgraph THIS["gateways/ · this directory"]
        L1["orders λ<br/>inventory λ"]
        L2["customer-database λ<br/>browsing-kb λ"]
        L3["sponsored-products λ<br/>organic-products λ"]
        L4["kb-query λ"]
    end

    A1 -->|"MCP · customer's JWT"| G1
    A2 -->|"MCP · customer's JWT"| G2
    A3 -->|"MCP · customer's JWT"| G3a
    A3 -->|"MCP · customer's JWT"| G3b
    A4 -->|"MCP · customer's JWT"| G4

    G1 -->|"tool name in client context"| L1
    G2 --> L2
    G3a --> L3
    G3b --> L3
    G4 --> L4

    L2 --> KB1[("PersonalizationKB<br/>Titan Embed v2 · S3 Vectors")]
    L4 --> KB2[("TroubleshootingKB<br/>Titan Embed v2 · S3 Vectors")]

    SCH["schemas/*-tools.json"] -.->|"read at synth by CDK,<br/>published as the target's tools"| GWS
```

## What every target does the same way

**The tool name arrives in the client context, not the event.** Tool arguments sit at the *root* of
the Lambda payload, so a target serving more than one tool cannot tell them apart from the event
alone. AgentCore Gateway puts the name in the Lambda client context under `bedrockAgentCoreToolName`,
prefixed with the target name — `orders___get_orders`, `kb-query___get_faq`. Every handler strips
everything up to the last `___`.

**The schema is the contract, and nothing enforces it.** Each `*-tools.json` is read off disk at
synth time by the agent's stack (`Json.readFile`) and handed to the gateway as the target's tool
schema. It is the only description of a tool the model ever sees. Nothing on the Java side generates
it and nothing checks that the two agree — the schema's snake_case names and the keys the handler
reads are kept in step by hand. **Editing a schema is a redeploy of the stack, not of the Lambda.**

Nor does the gateway validate arguments against the schema. Every "required", every range and every
cap a schema declares is documentation; the handler's own check is the one that fires, where there is
one.

**Failures come back as a 200-shaped 500, never as a throw.** The caller is a model deciding what to
say next, so every exception is caught and rendered as
`{ "statusCode": 500, "body": "{\"error\":…}" }`. A thrown exception would reach the model as a
gateway-level error with nothing in it worth reading.

**Every function is 512 MB, 30 seconds, and CloudWatch-only** unless it has a Knowledge Base to read
— a tool call happens inside an agent turn a customer is waiting on. `browsing-kb` and `kb-query`
additionally get `bedrock:Retrieve` and `bedrock:GetKnowledgeBase` on exactly one knowledge base ARN.

**Every module has a parent-less pom.** Each is built twice — in the repo-root reactor, and again in
isolation at deploy time where the *module directory* is the build context and nothing above it
exists. A module inheriting its Java release or dependency versions from the root pom would build
fine under `mvn package` and fail under `cdk deploy`. The duplication is deliberate.

## Where they diverge

|  | order-mgmt | personalization | product-rec | troubleshooting |
| --- | --- | --- | --- | --- |
| **Gateways** | 1 | 1 | **2** | 1 |
| **Targets / λ** | 2 | 2 | 2 | 1 |
| **Cedar policy** | **yes, ENFORCE** | no | no | no |
| **Response shape** | `{ data, count }` | `{ result }` prose | `{ data, count }` | `{ result }` prose |
| **Customer-scoped** | yes (`customer_id` filter) | yes (`customer_id` **required**) | no — one catalogue | no — product docs |
| **Downstream** | none | none *and* a Knowledge Base | none | a Knowledge Base |
| **Invokable by hand** | **yes** — falls back to `path` | no — 400 without client context | no — 400 | no — 400 |

Four of those are worth more than a table cell:

- **Only one gateway authorizes.** `order-management-gateway` attaches an AgentCore Policy engine in
  ENFORCE mode, and Cedar sees the model's arguments as `context.input` — which is what lets a
  `forbid` block `get_inventory` on an apple watch before any Lambda runs. The other three rely on
  the gateway's Cognito JWT check alone: clear it and you reach a Lambda. That is defensible for the
  two catalogues that are the same for everyone, and it is worth thinking about for personalization,
  where `customer_id` is an argument the agent supplies and nothing below it verifies.
- **`data`/`count` versus `result` is this project's convention, not AgentCore's.** Row-returning
  tools answer a JSON array and a count; the retrieval-backed and profile tools answer prose the
  model can pass through more or less intact. Both are a JSON *string* inside `body`, because that is
  the envelope the gateway expects.
- **Only the order-management pair survives a bare `aws lambda invoke`.** It falls back to matching
  `path` when there is no client context. The other five return `No tool name provided in context`
  rather than guessing, so a hand-run invoke has to supply the client context itself.
- **The `___` prefix is the target name, not the gateway name.** The two product-recommendation
  gateways have one target each, so `sponsored-products___…` and `organic-products___…` never
  collide — but a second target added to either gateway is what would make the prefix load-bearing
  there too.

## Two ways any of this gets deployed

`ToolLambda` in the CDK app picks one, from the same `-c nativeImage=true` flag that switches the
agents' container images:

|  | Default | `nativeImage=true` |
| --- | --- | --- |
| Package | Shaded jar (`orders-lambda.jar`, …) | Container image, GraalVM binary |
| Runtime | Managed Java 25 | Custom runtime (`provided.al2023`), ARM64 |
| Entry point | `OrdersHandler::handleRequest` | `src/native/java/NativeMain`, compiled in |
| Built by | Maven in the SAM build image | [`Dockerfile.native`](Dockerfile.native), one file for all seven |
| Invocation loop | the managed runtime's | [`shared/lambda-native-runtime`](shared/lambda-native-runtime/README.md), in the binary |
| Cold start | JVM start | ~10 ms |

A native Lambda *is* its own runtime, so the binary has to poll the Runtime API itself. That loop is
declared as an ordinary dependency **inside each module's `native` profile only**, and reachable only
from `src/native/java`, a source root only that profile adds — so the default build never compiles it
and never needs the module on its classpath. That is what keeps the jar `cdk deploy` produces exactly
what it was.

[`Dockerfile.native`](Dockerfile.native) is the one build in the repo whose context is *this
directory* rather than a module, precisely so `shared/lambda-native-runtime` is in reach; it installs
that module first, then builds whichever target `LAMBDA_MODULE` names.

CloudFormation switches a live function's packaging in place, so flipping the flag either way keeps
the function's name, its role, and the gateway target pointing at it.

## Building, running, checking

Built from the repository root — this directory has no aggregator POM of its own; the eight modules
are listed in the root `pom.xml`, with `lambda-native-runtime` ahead of the seven targets.

```bash
mvn -q test                                                      # every target's unit tests, no AWS calls
mvn -q -pl gateways/troubleshooting-gateway/lambdas/kb-query test # just one
mvn -Pnative native:compile                                      # from a module dir; needs GraalVM, produces target/bootstrap
```

Nothing here has an AWS call in its tests. Handlers run against their real repositories; the two
Knowledge Base targets substitute a recording stand-in for the Bedrock client through a
package-private constructor.

Deployment is the whole system at once, from the root — each gateway ships with its agent's stack:

```bash
./scripts/deploy-infrastructure.sh
```

and the deployed gateways are exercised for real with:

```bash
java -jar client/target/client-1.0.0.jar --verify-gateways   # all five ACTIVE, with their targets
./scripts/check-subagents.sh                                 # every agent answers, having reached its tools
./scripts/check-subagents.sh --verify-order-management       # just the one
```

`--verify-gateways` proves the gateway and its targets exist and are ACTIVE; only
`check-subagents.sh` proves a tool call actually returns something a model could use.

## Things that will bite you across all four

Each README carries the traps specific to its gateway. These are the ones that are not:

**A `limit` cap in a schema is not a cap.** Every schema declares a range; only
product-recommendation clamps, and even there `Math.min(limit, MAX_LIMIT)` leaves a *negative* limit
alone, which every repository reads as unlimited. `kb-query` passes `max_results` straight to
Bedrock. Harmless against a few dozen demo rows — worth fixing before any repository is backed by
something real.

**A non-numeric numeric argument is a 500, not a 400.** `Integer.parseInt("ten")` throws, the
catch-all renders it as a server failure, and the model sees the tool as broken rather than its
argument as wrong. Every *other* malformed argument in these targets is either a proper 400 or simply
matches nothing.

**Schemas are read off disk by path, not from the classpath.** The stacks hard-code
`../gateways/<gateway>/lambdas/<module>/src/main/resources/schemas/<name>-tools.json`, so moving or
renaming a schema file breaks synth with no compile error. `kb-query` is the odd one out, sitting
under `src/resources/schemas/` — not a Maven resource root, so it is never packaged into the jar.
Nothing reads it at runtime, so nothing breaks; copying a sibling's layout onto it would silently
move the file out from under the path the stack expects.

**Gateway logs need their own delivery.** `ObservabilityDelivery.forGateway` in each stack is what
puts the gateway hop into CloudWatch — called twice in the product-recommendation stack, once per
gateway. Without it a trace jumps from the agent straight to the tool result, and a Cedar denial, a
slow `Retrieve` or a cold Lambda has nothing explaining it.

**Static demo data means a repo edit is a redeploy, and a Knowledge Base edit may be neither.** The
five in-memory repositories ship inside the jar. The two Knowledge Bases ingest
[`knowledge-base-data/`](../knowledge-base-data) — and ingestion is an `onCreate`-only custom
resource, so editing those files and redeploying uploads them to S3 and leaves the vector index
holding the old ones. `aws bedrock-agent start-ingestion-job` is how the change gets picked up.

**The browser agent has no gateway.** It reaches its tools through the AgentCore Browser module
instead, so none of this applies to it. Seven Lambdas across five gateways are the whole set.
