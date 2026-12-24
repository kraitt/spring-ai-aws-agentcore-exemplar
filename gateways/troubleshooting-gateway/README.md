# Troubleshooting Gateway

The single Lambda target behind the AgentCore Gateway the
[Troubleshooting Agent](../../agents/troubleshooting-agent/README.md) calls, and the tool schema
that publishes it as three MCP tools.

**The gateway itself is not declared here.** It is an AgentCore resource created by
`TroubleshootingAgentStack` through the shared gateway custom resource. This directory holds only
what the gateway points at: one Java function and the JSON that describes its tools to a model.

This is the smallest gateway in the repo, and the only one whose tools are all the same call. Its
siblings — [order-management](../order-management-gateway/README.md),
[personalization](../personalization-gateway/README.md) and
[product-recommendation](../product-recommendation-gateway/README.md) — put two targets behind a
gateway (or, in the last case, two gateways behind an agent). Here there is one target, one
downstream dependency, and three tools that all end in `Retrieve` against the same Bedrock
Knowledge Base. What differs between them is only the query the handler composes and the shape it
renders the answer in.

```mermaid
flowchart LR
    AGENT["Troubleshooting Agent<br/>one MCP session per invocation"]

    subgraph GW["AgentCore Gateway · troubleshooting-gateway"]
        MCP["MCP streamable HTTP<br/>Cognito JWT inbound"]
    end

    subgraph THIS["this directory"]
        direction TB
        subgraph T1["target: kb-query"]
            KS["kb-query-tools.json"]
            KH["KbQueryHandler"]
            RPT["TroubleshootingReport<br/>renders the two guided tools as prose"]
            BKB["BedrockTroubleshootingKnowledgeBase"]
            KH --> RPT
            KH --> BKB
        end
    end

    AGENT -->|"tools/call"| MCP
    MCP -->|"query_knowledge_base<br/>search_troubleshooting<br/>get_faq"| KH

    KS -.->|"read at synth by CDK,<br/>published as the target's tools"| MCP

    BKB -->|"Retrieve · vector search, no filter"| KB["Bedrock Knowledge Base<br/>Titan Embed v2 · S3 Vectors<br/>faq.txt · ts_guide.txt"]

    KH -->|"{ statusCode, body: '{result}' }"| MCP
```

**There is no Cedar policy engine on this gateway.** `order-management-gateway` attaches one; this
one does not, so every tool call that clears the gateway's Cognito JWT check reaches the Lambda.
Nothing here is customer-scoped — the knowledge base holds product documentation, not customer
data — which is why that is defensible, and why this target takes no `customer_id` at all.

## One tool call, end to end

```mermaid
sequenceDiagram
    autonumber
    participant A as Agent
    participant G as troubleshooting-gateway
    participant L as KbQueryHandler
    participant B as BedrockTroubleshootingKnowledgeBase
    participant K as Bedrock Knowledge Base

    A->>G: tools/call search_troubleshooting { product_name: "headphones", issue_type: "bluetooth" }
    G->>L: invoke · arguments as the event, tool name in client context
    L->>L: fullToolName(context) → strip "kb-query___" prefix
    L->>L: compose "headphones bluetooth troubleshooting", 3 results
    L->>B: query(text, 3)
    B->>K: Retrieve · numberOfResults 3
    K-->>B: chunks with cosine scores and metadata
    B-->>L: [KnowledgeBaseResult]
    L->>L: TroubleshootingReport.troubleshootingGuide(…)
    L-->>G: { statusCode: 200, body: "{\"result\":\"Troubleshooting Guide for Headphones…\"}" }
    G-->>A: tool result
```

Three things are load-bearing and easy to miss:

**The tool name is not in the event.** Arguments sit at the root of the payload, and this one
target serves three tools, so the handler cannot tell them apart from the event alone. The gateway
passes the name in the Lambda *client context* under `bedrockAgentCoreToolName`, prefixed with the
target name — `kb-query___search_troubleshooting`. The handler strips everything up to the last
`___`, so an unprefixed name works too.

**Absent that client context, the handler returns 400 rather than guessing.** This sides with the
personalization and product-recommendation targets and parts company with the order-management
pair, which falls back to matching `path` and so stays invokable by a bare `aws lambda invoke`.
Here a direct invoke has to supply the client context itself, or it gets `No tool name provided in
context` back.

**Failures come back as a 200-shaped 500, never as a throw.** The caller is a model deciding what
to say next, so every exception is caught and rendered as `{ "statusCode": 500, "body":
"{\"error\":…}" }`. A thrown exception would reach the model as a gateway-level error with nothing
in it worth reading. The two guided tools go further and never report a retrieval failure as an
error at all — see [Things worth knowing](#things-worth-knowing).

## The tools

| Tool | Arguments | Retrieval query | Results | Returns |
| --- | --- | --- | --- | --- |
| `query_knowledge_base` | `query` (**required**), `max_results` | the `query` verbatim | `max_results`, default 5 | `{ result: [{ content, score, metadata }] }` — raw chunks |
| `search_troubleshooting` | `product_name`, `issue_type` (**both required**) | `"<product> <issue> troubleshooting"` | 3, fixed | `{ result: "<prose guide>" }` |
| `get_faq` | `product_name` (**required**) | `"<product> FAQ frequently asked questions"` | 5, fixed | `{ result: "<prose FAQ>" }` |

All three are the same vector search over the same two documents. The split is about *presentation*,
not about data: `query_knowledge_base` hands the model the chunks and their scores and lets it
interpret them; the two guided tools compose the query themselves and render the result as numbered
prose the model can pass through to a customer more or less intact.

`TroubleshootingReport` does that rendering. A troubleshooting guide numbers each chunk as
`Solution N` and prints its score as `(Confidence: 0.84)`; an FAQ numbers each chunk as `FAQ N` and
drops the score, on the grounds that a similarity number is noise to someone reading a warranty
answer. Both title-case the arguments into the heading, so `wireless HEADPHONES` and `battery
drain` come out as `Troubleshooting Guide for Wireless Headphones - Battery Drain Issues:`.

Retrieving nothing is not an error. `search_troubleshooting` answers `No troubleshooting
information found for headphones bluetooth issues.` and `get_faq` answers `No FAQ information found
for headphones.` — which is the right shape for this agent, whose system prompt forbids inventing
repair steps.

`result` is always a JSON *string* in `body`, because that is the envelope the gateway expects.
Note the key: these three use `result` where the row-returning tools on the order-management and
product-recommendation gateways use a `data`/`count` pair. Neither is imposed by AgentCore.

### The schema is the contract

`lambdas/kb-query/src/resources/schemas/kb-query-tools.json` is read at synth time by
`TroubleshootingAgentStack` (`Json.readFile`) and handed to the gateway as the target's tool schema.
It is the only description of these tools the model ever sees — there is no annotation on the Java
side that generates it, and nothing checks that it agrees with the handler. The snake_case property
names in the schema and the keys `KbQueryHandler` reads have to be kept in step by hand. Editing the
schema is a redeploy of the stack, not of the Lambda.

**Note the path.** Every sibling keeps its schema under `src/main/resources/schemas/`; this one sits
under `src/resources/schemas/`, which is not a Maven resource root, so the file is never packaged
into the jar. Nothing reads it at runtime, so nothing breaks — CDK reads it off disk — but the
module is the odd one out, and copying a sibling's layout here would silently move the file out from
under the path the stack hard-codes.

### The data

The knowledge base is `TroubleshootingKB-<env>`, declared in `KnowledgeBaseStack`: Titan Embed Text
v2 (1024 dimensions, cosine) over an S3 Vectors index, ingesting the `faqs/` prefix of the
troubleshooting data bucket. That prefix is exactly two files from
[`knowledge-base-data/faqs`](../../knowledge-base-data/faqs):

- **`ts_guide.txt`** — 14 products, each with an issue id (`HD001`, `SW001`, `PC003`, …) and three
  numbered problems with a one-line suggested solution. This is the entire corpus of repair advice
  the agent is allowed to give.
- **`faq.txt`** — the same 14 products, each with three questions: warranty period, third-party
  accessories, user manual.

Neither file has a `.metadata.json` sidecar, unlike the personalization gateway's browsing history.
So there is no ingested metadata to filter on and no way to tell the two documents apart at query
time — the `metadata` that `query_knowledge_base` returns carries only Bedrock's own source-uri and
chunk keys. The data source sets no `vectorIngestionConfiguration` either, so ingestion uses
Bedrock's default fixed-size chunking. Both facts have consequences worth reading below.

## Two ways this gets deployed

`ToolLambda` in the CDK app picks one, from the same `-c nativeImage=true` flag that switches the
agents' images:

| | Default | `nativeImage=true` |
| --- | --- | --- |
| Package | Shaded jar (`kb-query-lambda.jar`) | Container image, GraalVM binary |
| Runtime | Managed Java 25 | Custom runtime (`provided.al2023`), ARM64 |
| Entry point | `KbQueryHandler::handleRequest` | `src/native/java/NativeMain`, compiled in |
| Built by | Maven in the SAM build image | [`gateways/Dockerfile.native`](../Dockerfile.native) |
| Cold start | JVM start | ~10 ms |

A native Lambda *is* its own runtime, so the binary carries the invocation loop itself — that comes
from [`gateways/shared/lambda-native-runtime`](../shared/lambda-native-runtime), declared as an
ordinary dependency inside the module's `native` profile and reachable only from `src/native/java`,
a source root only that profile adds. The default build never compiles it and never needs the module
on its classpath, which is what keeps the jar `cdk deploy` produces exactly what it was.

CloudFormation switches a live function's packaging in place, so flipping the flag keeps the
function's name, its role, and the gateway target pointing at it.

The function gets 512 MB and a 30-second timeout, because a tool call happens inside an agent turn a
customer is waiting on. On top of CloudWatch logging it gets `bedrock:Retrieve` and
`bedrock:GetKnowledgeBase` on exactly one knowledge base ARN, and `KNOWLEDGE_BASE_ID` in its
environment. There is no fallback for that variable: `query` throws
`KNOWLEDGE_BASE_ID environment variable not set` rather than guessing a name, which surfaces to the
model as a 500 from `query_knowledge_base` and as prose from the other two.

The AWS SDK dependency excludes the Netty and Apache HTTP clients in favour of the JDK's
`UrlConnectionHttpClient`. One blocking call per invocation does not need a full async stack, and
leaving it out keeps both the deployment package and the cold start small.

### Why the module has a parent-less pom

`pom.xml` is standalone and duplicates its configuration on purpose. The module is built twice: in
the repo-root reactor, and again in isolation at deploy time, where the *module directory* is the
build context and nothing above it exists. A module inheriting from the root pom would build fine
under `mvn package` and fail under `cdk deploy`.

## Building and testing

```bash
mvn -pl gateways/troubleshooting-gateway/lambdas/kb-query test   # from the repo root
mvn test                                                        # or from the module directory
mvn -Pnative native:compile                                     # needs GraalVM; produces target/bootstrap
```

Twenty-one unit tests, no AWS calls. `KbQueryHandlerTest` substitutes a recording
`TroubleshootingKnowledgeBase` for the Bedrock one — the seam the package-private constructor exists
for — and pins the composed query and result count for each of the three tools, the `max_results`
default, `max_results` arriving as either a number or a string, every required-argument rejection,
the unknown-tool and missing-tool-name 400s, and the asymmetry between how the raw tool and the
guided tools report a retrieval failure. `BedrockTroubleshootingKnowledgeBaseTest` covers the
`Retrieve` request and the `Document` metadata unwrapping against a stub client.
`TroubleshootingReportTest` pins the rendered prose, including the two-decimal confidence formatting
and the title-casing, as text blocks — so a change to the wording fails here rather than in a
conversation.

Deployed by `TroubleshootingAgentStack` as part of `./scripts/deploy-infrastructure.sh`. Verified end
to end against the live gateway with:

```bash
./scripts/check-subagents.sh --verify-troubleshooting        # agent answers, and reached these tools
java -jar client/target/client-1.0.0.jar --verify-gateways   # gateway ACTIVE with its target
```

## Things worth knowing

**A chunk is not a solution, and the guided tools label it as one.**
`search_troubleshooting` numbers each retrieved chunk `Solution 1`, `Solution 2`, `Solution 3`. With
Bedrock's default fixed-size chunking over `ts_guide.txt`, whose per-product blocks are short, a
single chunk holds several unrelated products' problems and solutions. So "Solution 1" is really
"the chunk that scored highest", and it typically contains the smartwatch and the speaker alongside
the headphones the customer asked about. The model is left to pick out the relevant part, and
nothing in the rendered text tells it that it should.

**The FAQ answers are identical for all fourteen products.** Every product in `faq.txt` has the same
three Q&As, verbatim — one-year warranty, third-party accessories, user manual. Only the product
name differs, so the embedding of one product's FAQ block is nearly indistinguishable from another's.
`get_faq` for the ProMax Laptop and `get_faq` for the ZenSound Headphones will return substantially
the same text, and a model asked a product-specific FAQ question has essentially no product-specific
answer available to it. This is demo data doing its job badly rather than a code defect, but it is
the first thing to fix before this tool is judged on its answers.

**Nothing separates the FAQ document from the troubleshooting document.** Both are ingested into one
index with no metadata sidecars, and neither tool filters — `get_faq` searches the whole corpus and
can return troubleshooting-guide chunks, `search_troubleshooting` can return FAQ chunks. The only
thing steering each tool at the right document is the wording of the query it composes
(`"… FAQ frequently asked questions"` versus `"… troubleshooting"`), against a corpus small enough
that vector search has little to discriminate on. Adding a `.metadata.json` per file and a retrieval
filter is the fix, and it is exactly what the personalization gateway already does for
`customer_id`.

**"Confidence" is cosine similarity wearing a better name.** `TroubleshootingReport` prints
`result.score()` as `(Confidence: 0.84)`. That is the vector store's similarity between the composed
query and the chunk — it says nothing about whether the solution is correct, applies to the product
asked about, or exists in the chunk at all. Over a corpus of two homogeneous documents, everything
scores middling-to-high. The model sees a number that looks like a warranty on the answer, and can
relay it to a customer as one.

**A retrieval failure reaches the model as an answer, not as an error.** `query_knowledge_base` lets
the exception reach the catch-all and returns a 500. The two guided tools catch `RuntimeException`
themselves and return **200** with `Error searching troubleshooting information: …` or
`Error retrieving FAQ information: …` as the answer text. That is deliberate — a degraded knowledge
base degrades one answer instead of aborting the conversation — but the model is now holding a
string it may summarise, paraphrase, or read out. The same underlying throttle produces a tool error
on one tool and a sentence on the other two.

**`max_results` is uncapped.** The siblings clamp their `limit` at `MAX_LIMIT`; this handler passes
whatever it parses straight through to `numberOfResults`. The schema says "default: 5" and nothing
more, so a model asking for 500 gets Bedrock's validation error back, rendered by the catch-all as a
500. Negative and zero values go the same way. It only applies to `query_knowledge_base` — the
guided tools hard-code 3 and 5 and ignore the argument, which the schema correctly does not advertise.

**A non-numeric `max_results` is a 500, not a 400.** `Integer.parseInt` on `"five"` throws
`NumberFormatException`, which the catch-all renders as a server failure. Every other malformed
argument in this target gets a proper 400 with a message naming the parameter; this one alone reads
to the model as the tool being broken.

**Re-ingestion does not happen on redeploy.** `TroubleshootingIngestion` in `KnowledgeBaseStack` is
an `AwsCustomResource` with only an `onCreate` call. Editing `knowledge-base-data/faqs` and
redeploying uploads the new files to S3 and leaves the vector index holding the old ones — the tools
keep answering from content that no longer matches the repo. Starting an ingestion job by hand
(`aws bedrock-agent start-ingestion-job`) is the way to pick the change up.

**The data source is `RETAIN` on delete, on purpose.** Both knowledge bases set
`dataDeletionPolicy("RETAIN")` so teardown does not depend on the vector store still being
reachable. With the default, Bedrock tries to purge vectors from an index CloudFormation may already
have removed, the data source delete fails, and the whole stack is stuck.

**Gateway logs need their own delivery.** `ObservabilityDelivery.forGateway` in the stack, under
`troubleshooting-gateway`, is what puts the gateway hop into CloudWatch. Without it a trace jumps
from the agent straight to the tool result, with nothing explaining a slow `Retrieve` in between —
and `Retrieve` is the only thing this target does.
