# Personalization Gateway

The two Lambda targets behind the AgentCore Gateway the
[Personalization Agent](../../agents/personalization-agent/README.md) calls, and the tool schemas
that publish them as MCP tools.

**The gateway itself is not declared here.** It is an AgentCore resource created by
`PersonalizationAgentStack` through the shared gateway custom resource. This directory holds only
what the gateway points at: two Java functions and the JSON that describes them to a model.

The pair is deliberately mismatched. `customer-database` is pure compute over ten in-memory
profiles and pulls in no AWS SDK at all; `browsing-kb` does nothing but call `Retrieve` against a
Bedrock Knowledge Base. Between them they cover both shapes a gateway target takes — a fixed
dataset, and a live retrieval — behind one MCP session.

```mermaid
flowchart LR
    AGENT["Personalization Agent<br/>one MCP session per invocation"]

    subgraph GW["AgentCore Gateway · personalization-gateway"]
        MCP["MCP streamable HTTP<br/>Cognito JWT inbound"]
    end

    subgraph THIS["this directory"]
        direction TB
        subgraph T1["target: customer-database"]
            CS["customer-database-tools.json"]
            CH["CustomerDatabaseHandler<br/>CustomerRepository · 10 profiles"]
        end
        subgraph T2["target: browsing-kb"]
            BS["browsing-kb-tools.json"]
            BH["BrowsingKbHandler<br/>BedrockBrowsingKnowledgeBase"]
        end
    end

    AGENT -->|"tools/call"| MCP
    MCP -->|"get_profile<br/>get_similar_insights"| CH
    MCP -->|"get_browsing_behavior"| BH

    BH -->|"Retrieve · filter customer_id = CUST007"| KB["Bedrock Knowledge Base<br/>Titan Embed v2 · S3 Vectors"]

    CS -.->|"read at synth by CDK,<br/>published as the target's tools"| MCP
    BS -.-> MCP

    CH -->|"{ statusCode, body: '{result}' }"| MCP
    BH --> MCP
```

**There is no Cedar policy engine on this gateway.** Its sibling
[order-management-gateway](../order-management-gateway/README.md) attaches one; this one does not,
so every tool call that clears the gateway's Cognito JWT check reaches a Lambda. What scopes a
call to one customer is the `customer_id` argument, and nothing below the agent re-derives it —
see [Things worth knowing](#things-worth-knowing).

## One tool call, end to end

```mermaid
sequenceDiagram
    autonumber
    participant A as Agent
    participant G as Gateway
    participant L as BrowsingKbHandler
    participant K as Bedrock Knowledge Base

    A->>G: tools/call get_browsing_behavior { customer_id: "cust007", limit: 3 }
    G->>L: invoke · arguments as the event, tool name in client context
    L->>L: toolName(context) → strip "browsing-kb___" prefix
    L->>L: customer_id present? limit parsed (number or string)
    L->>K: Retrieve · fixed query text, numberOfResults 3,<br/>filter customer_id == "CUST007"
    K-->>L: chunks + relevance scores
    L->>L: BrowsingBehaviorReport.render · truncate each chunk to 200 chars
    L-->>G: { statusCode: 200, body: "{\"result\":\"Browsing Behavior for cust007 …\"}" }
    G-->>A: tool result
```

Three things are load-bearing and easy to miss:

**The tool name is not in the event.** Arguments sit at the root of the payload, so
`customer-database`, which serves two tools, cannot tell them apart from the event alone. The
gateway passes the name in the Lambda *client context* under `bedrockAgentCoreToolName`, prefixed
with the target name — `customer-database___get_profile`. Both handlers strip everything up to the
last `___`.

**Absent that client context, these handlers return 400 rather than guessing.** This is where they
part company with the order-management pair, which falls back to matching `path` and so stays
invokable by a bare `aws lambda invoke`. Here a direct invoke has to supply the client context
itself, or it gets `No tool name provided in context` back.

**Failures come back as a 200-shaped 500, never as a throw.** The caller is a model deciding what
to say next, so every exception is caught and rendered as `{ "statusCode": 500, "body":
"{\"error\":…}" }`. A thrown exception would reach the model as a gateway-level error with nothing
in it worth reading.

## The tools

| Tool | Arguments | Returns |
| --- | --- | --- |
| `get_profile` | `customer_id` (required) | `{ result }` — a ten-line plain-text profile |
| `get_similar_insights` | `customer_id` (required) | `{ result }` — up to five *other* customers, with the traits each shares |
| `get_browsing_behavior` | `customer_id` (required), `limit` (default 5) | `{ result }` — numbered session summaries with relevance scores |

**Every response is prose, not rows.** `body` is a JSON string wrapping a single `result` key whose
value is text the model reads directly — `Customer Profile for cust007:\nAge: 26\n…`. The
row-returning tools elsewhere in this project answer `{ data: [...], count }`; nothing about
AgentCore requires either shape, and these three chose the one that needs no further rendering
before it reaches a prompt. Errors use the same envelope with `error` in place of `result`.

`get_similar_insights` is named for what it returns and not for what you pass it: the `customer_id`
argument identifies the customer to find *matches for*, and none of that customer's own data comes
back. The schema says so explicitly, because a model given only the name reliably assumes
otherwise.

### The schemas are the contract

`schemas/customer-database-tools.json` and `schemas/browsing-kb-tools.json` are read at synth time
by `PersonalizationAgentStack` (`Json.readFile`) and handed to the gateway as each target's tool
schema. They are the only description of these tools the model ever sees — there is no annotation
on the Java side that generates them, and nothing checks that they agree with the handler.

So the tool names in the schema and the `PROFILE_TOOL` / `SIMILAR_INSIGHTS_TOOL` /
`BROWSING_BEHAVIOR_TOOL` constants in the handlers have to be kept in step by hand. Editing a
schema is a redeploy of the stack, not of the Lambda.

### The data

`CustomerRepository` holds ten static profiles, `cust001`–`cust010`, across five preferred
categories (`computer`, `watch`, `headphones`, `speaker`, `phone`), four loyalty tiers and three
price ranges. In-memory demo data, so there is no database to provision and a profile lookup is
pure compute.

The browsing history is not here. It lives in
[`knowledge-base-data/browsing-history`](../../knowledge-base-data/browsing-history) as sixteen `custNNN.txt` files,
each with a `.metadata.json` carrying an upper-cased `customer_id` attribute. `KnowledgeBaseStack`
uploads that directory to S3, ingests it into `PersonalizationKB-<env>` (Titan Embed Text v2, S3
Vectors), and passes the resulting id to this Lambda as `KNOWLEDGE_BASE_ID`. The metadata attribute
is what makes per-customer filtering possible at all.

## Two ways this gets deployed

`ToolLambda` in the CDK app picks one, from the same `-c nativeImage=true` flag that switches the
agents' images:

| | Default | `nativeImage=true` |
| --- | --- | --- |
| Package | Shaded jar (`customer-database-lambda.jar`, `browsing-kb-lambda.jar`) | Container image, GraalVM binary |
| Runtime | Managed Java 25 | Custom runtime (`provided.al2023`), ARM64 |
| Entry point | `CustomerDatabaseHandler::handleRequest` / `BrowsingKbHandler::handleRequest` | `src/native/java/NativeMain`, compiled in |
| Built by | Maven in the SAM build image | [`gateways/Dockerfile.native`](../Dockerfile.native) |
| Cold start | JVM start | ~10 ms |

A native Lambda *is* its own runtime, so the binary carries the invocation loop itself — that comes
from [`gateways/shared/lambda-native-runtime`](../shared/lambda-native-runtime), declared as an
ordinary dependency inside each module's `native` profile and reachable only from `src/native/java`,
a source root only that profile adds. The default build never compiles it and never needs the
module on its classpath, which is what keeps the jar `cdk deploy` produces exactly what it was.

CloudFormation switches a live function's packaging in place, so flipping the flag keeps the
function's name, its role, and the gateway target pointing at it.

Both functions get 512 MB and a 30-second timeout, because a tool call happens inside an agent turn
a customer is waiting on. `browsing-kb` additionally gets `bedrock:Retrieve` and
`bedrock:GetKnowledgeBase` on exactly one knowledge base ARN; `customer-database` gets no AWS
permissions beyond CloudWatch logging, having nothing to call.

### Why each module has a parent-less pom

Both `pom.xml` files are standalone and duplicate their configuration on purpose. Every module is
built twice: in the repo-root reactor, and again in isolation at deploy time, where the *module
directory* is the build context and nothing above it exists. A module inheriting from the root pom
would build fine under `mvn package` and fail under `cdk deploy`.

## Building and testing

```bash
mvn -pl gateways/personalization-gateway/lambdas/customer-database,gateways/personalization-gateway/lambdas/browsing-kb test   # from the repo root
mvn test                                                       # or from either module directory
mvn -Pnative native:compile                                    # needs GraalVM; produces target/bootstrap
```

Twenty-eight unit tests, no AWS calls. `customer-database` runs the handler against its real
repository. `browsing-kb` substitutes a recording `BrowsingKnowledgeBase` for the Bedrock one — the
seam the package-private constructor exists for — and covers the retrieval request separately, so
the `customer_id` upper-casing and the `numberOfResults` mapping are asserted without a live
knowledge base. Both cover the missing-tool-name and missing-`customer_id` rejections and the
500 envelope.

Deployed by `PersonalizationAgentStack` as part of `./scripts/deploy-infrastructure.sh`. Verified end to end
against the live gateway with:

```bash
./scripts/check-subagents.sh --verify-personalization    # agent answers, and reached these tools
java -jar client/target/client-1.0.0.jar --verify-gateways   # gateway ACTIVE with both targets
```

## Things worth knowing

**`customer_id` is an argument, not an identity.** The gateway authenticates the caller's Cognito
JWT, but neither Lambda compares the `customer_id` it was handed against that token, and there is
no Cedar policy here to do it either. Tenant isolation rests entirely on the agent above passing
the right id — which it does, refusing to run without one, and relaying the customer's own token.
Worth knowing before this pattern is copied somewhere the caller is less trusted: the KB metadata
filter is a very good *scoping* mechanism sitting on a value nothing below the agent verifies.

**The profile database knows ten customers; the knowledge base knows sixteen.** `cust011`–`cust016`
have browsing history and no profile, so `get_browsing_behavior` answers for them while
`get_profile` returns `Customer cust011 not found` — an inconsistency a model will happily narrate
as a fact about the customer. Adding a profile means editing `CustomerRepository`; adding history
means dropping two files in `knowledge-base-data/browsing-history` and re-ingesting.

**Case is handled twice, differently.** `CustomerRepository` matches ids with `equalsIgnoreCase`.
The KB filter instead upper-cases the id before comparing, because the ingested metadata stores
`CUST007`. Both accept whatever casing the model produces; neither normalises on the way in, so the
two conversions have to stay correct independently.

**A knowledge base failure is reported as "no history", not as an error.** `sessions` catches every
`RuntimeException`, logs it to stdout and returns an empty list, which renders as `No browsing
behavior found for customer cust007`. That is deliberate — a degraded knowledge base degrades one
answer instead of failing the conversation — but it makes a broken retrieval indistinguishable from
a customer who has never browsed. CloudWatch is the only place the difference shows, under
`Knowledge Base query error`.

**The `KNOWLEDGE_BASE_ID` fallback cannot work.** `DEFAULT_KNOWLEDGE_BASE_ID` is
`PersonalizationKB-dev`, which is the knowledge base's *name*; `Retrieve` wants its id. The stack
always sets the environment variable, so the default is only ever reached by a hand-run invoke —
where, per the paragraph above, it surfaces as an empty result rather than as a complaint about the
id.

**The retrieval query is a constant.** Sessions are stored as free text with nothing to match a
user's question against, so the vector search always runs `browsing session product viewed
actions` and lets the metadata filter do the real work. `limit` is `numberOfResults` on that fixed
query. The relevance scores reported to the model are therefore similarity to that constant, not to
anything the customer asked — a customer with one document gets a score, and it means very little.

**"Similar" means any one trait of three, and the cap is not a ranking.** `findSimilar` keeps
customers sharing the target's preferred category *or* price range *or* loyalty tier, then takes
the first five in dataset order. There is no scoring, so a customer matching on all three traits
can be dropped in favour of one matching on loyalty tier alone. With ten rows the cap rarely bites;
it would need a real ranking before the dataset grew.

**Chunks are truncated at 200 characters.** `BrowsingBehaviorReport` clips each session so that
five of them stay a useful share of the agent's context. A session longer than that reaches the
model with a trailing `...` and no indication of how much is missing.

**Gateway logs need their own delivery.** `ObservabilityDelivery.forGateway` in the stack is what
puts the gateway hop into CloudWatch. Without it a trace jumps from the agent straight to the tool
result, with nothing explaining a slow `Retrieve` in between.
