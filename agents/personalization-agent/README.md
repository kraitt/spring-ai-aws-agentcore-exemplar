# Personalization Agent

Builds a personalized picture of **one customer** — demographics, preferences, and browsing
behaviour — from tools it does not own, and remembers the conversation between invocations.

The agent ships with no tools compiled into it. Every invocation opens a fresh MCP session to an
**AgentCore Gateway** *as the customer being served*, asks the gateway what tools it has, hands
those to the model for the length of that one call, and closes the session on the way out. The
gateway fronts two Java Lambdas — a customer profile database and a browsing-history reader that
queries a **Bedrock Knowledge Base**.

Two things separate it from the other sub-agents in this repo. It **keeps conversation history**,
in AgentCore short term memory, partitioned so that two customers — or two sessions of the same
customer — never see each other's turns. And it **refuses to guess who it is serving**: a request
without a `customer_id` or a `session_id` is answered with an error rather than a default, because
the whole answer is about one named person.

```mermaid
flowchart LR
    SUP["Supervisor agent<br/>findCustomerPreferences tool"]

    subgraph RUNTIME["AgentCore Runtime · this container"]
        direction TB
        CTRL["PersonalizationAgentController<br/>@AgentCoreInvocation"]
        GUARD["GuardrailAdvisor"]
        MEM["MessageChatMemoryAdvisor<br/>20-message window"]
        CHAT["Spring AI ChatClient"]
        PROV["GatewayToolProvider<br/>opens one MCP session per call"]
        CTRL --> GUARD --> MEM --> CHAT
        CTRL -->|"Bearer token"| PROV
        PROV -->|"tool callbacks"| CHAT
    end

    SUP -->|"POST /invocations<br/>Bearer JWT + customer_id + session_id"| CTRL
    CTRL -->|"{ response }"| SUP

    GUARD -->|"ApplyGuardrail<br/>input and output"| GR["Bedrock Guardrail"]
    CHAT -->|"Converse + tool calling"| MODEL["Amazon Nova Pro"]
    MEM -->|"events keyed customerId:sessionId"| STM["AgentCore Memory<br/>short term events"]

    PROV -->|"MCP streamable HTTP<br/>customer's token relayed"| GW

    subgraph GWBOX["AgentCore Gateway"]
        GW["personalization-gateway<br/>Cognito JWT inbound"]
    end

    GW -->|"get_profile<br/>get_similar_insights"| L1["CustomerDatabaseLambda"]
    GW -->|"get_browsing_behavior"| L2["BrowsingKbLambda"]

    L2 -->|"Retrieve, filtered on customer_id"| KB["Bedrock Knowledge Base<br/>Titan Embed v2 · S3 Vectors"]

    RUNTIME -.->|"OTLP"| OTEL["CloudWatch<br/>GenAI Observability"]
    GWBOX -.->|"log + span delivery"| OTEL
```

## One turn, end to end

```mermaid
sequenceDiagram
    autonumber
    participant SUP as Supervisor
    participant RT as AgentCore Runtime
    participant C as Controller
    participant P as GatewayToolProvider
    participant G as AgentCore Gateway
    participant M as AgentCore Memory
    participant BR as Amazon Bedrock
    participant L as Customer DB / Browsing KB Lambda

    SUP->>RT: POST /invocations · Bearer JWT
    RT->>RT: validate JWT against the Cognito pool
    RT->>C: query + customer_id + session_id + jwt_token
    C->>C: no session_id, no customer_id or no token? answer, don't call the model
    C->>P: open(token)
    P->>G: initialize (MCP) as the customer
    P->>G: listTools, following nextCursor to the last page
    G-->>P: get_profile · get_similar_insights · get_browsing_behavior
    C->>BR: ApplyGuardrail (INPUT)
    BR-->>C: none / GUARDRAIL_INTERVENED
    C->>M: read the last 20 messages for customerId:sessionId
    C->>BR: Converse · system prompt names the customer twice · tools attached
    BR-->>C: tool call, e.g. get_browsing_behavior(customer_id)
    C->>G: tools/call over the same session
    G->>L: invoke target Lambda
    L-->>G: profile / similar customers / browsing sessions
    G-->>C: tool result
    C->>BR: Converse continues to a final answer
    C->>BR: ApplyGuardrail (OUTPUT)
    C->>M: write this turn's messages back
    C-->>SUP: { response }
    Note over P,G: the session closes with the try-with-resources,<br/>so nothing outlives the invocation
```

The per-request session is the whole design. The supervisor invokes this runtime for different
customers concurrently, and the gateway authorizes against the bearer token the session was opened
with, so one shared long-lived client would hand every caller the first caller's authority.

The system prompt is built per request rather than as a builder default, because it names the
customer and that changes from one invocation to the next. It names them **twice** — deliberately:
the second mention is what stops the model following a customer id mentioned in the question
itself. Failures are *returned*, not thrown — the caller is the supervisor's model deciding what to
say next, and a message it can read beats a stack trace it cannot.

## Bedrock and AgentCore capabilities in use

| Capability | Where it appears | What it is doing here |
| --- | --- | --- |
| **AgentCore Runtime** | `PersonalizationAgentStack`, `spring-ai-agentcore-runtime-starter` | Serverless ARM64 container with per-session isolation. Exposes `POST /invocations` and `/ping` on 8080; the invocation is an ordinary Spring bean method annotated `@AgentCoreInvocation`. `networkMode: PUBLIC`. |
| **AgentCore Gateway** | `GATEWAY_ID`, `GatewayToolProvider`, `GatewaySession` | The agent's only source of data. Two Lambda targets (`customer-database`, `browsing-kb`) published as three MCP tools. Reached over MCP streamable HTTP at `https://{id}.gateway.bedrock-agentcore.{region}.amazonaws.com/mcp`. A session is opened **per invocation**, never shared. |
| **AgentCore Identity** | `customJwtAuthorizer` on both runtime and gateway; `requestHeaderAllowlist: [Authorization]` | Inbound *and* outbound. The runtime validates the customer's Cognito JWT before the container sees the request; the allowlist is what lets the token itself through. The agent then **relays that same token** to the gateway, so the gateway authorizes as the customer rather than as the runtime's execution role. |
| **AgentCore Memory — short term** | `spring-ai-agentcore-memory`, `AGENTCORE_MEMORY_MEMORYID`, `MessageChatMemoryAdvisor` | Conversation history survives across invocations of this runtime. Turns are stored as events on the shared `customer_support_memory` resource under a `customerId:sessionId` key, and a 20-message window is handed back to the model. The supervisor appends `-personalization` to its own session id before invoking, so this agent's history sits in its own namespace rather than sharing the supervisor's. |
| **AgentCore Observability** | `AGENT_OBSERVABILITY_ENABLED`, `UNIFIED_TRACES_DESTINATION_ENABLED`, `ObservabilityDelivery.forGateway`, `management.*` in `application.yaml` | Spring AI's Micrometer observations (`gen_ai.*` spans, token usage) bridged onto OpenTelemetry and exported over OTLP to the collector the runtime provides. Sampling is 1.0. `custom.agent.invocations` counts authenticated turns. The gateway gets its own log and span delivery — without it the trace jumps from agent to tool result with nothing explaining the gateway hop. |
| **Bedrock Converse** | `spring-ai-starter-model-bedrock-converse` | `eu.amazon.nova-pro-v1:0`, 8192 max tokens, with tool calling. The model decides which gateway tools to call and in what order. |
| **Bedrock Prompt Management** | `BedrockSystemPromptTemplate`, `PersonalizationSystemPrompt` in the CDK app | The agent's instructions are not in this image. `GetPrompt` is called once at startup against a pinned version. The `{{customer}}` placeholder is substituted here per request, because Bedrock only expands variables for callers that invoke a prompt by ARN. A missing prompt is **fatal**: the agent refuses to start. |
| **Bedrock Guardrails** | `GuardrailAdvisor`, `GuardrailConfiguration` | `ApplyGuardrail` called out of band — on the customer's prompt before the model sees it, and on the finished answer before the caller does. Spring AI's Converse model has no guardrail plumbing of its own. Registered through a `ChatClientCustomizer`, so no call site has to remember it, and ordered ahead of the memory advisor so it screens the customer's own words. Fails **closed**: an unreachable guardrail aborts the turn rather than quietly running unguarded. |
| **Bedrock Knowledge Bases** | `BrowsingKbLambda`, `BedrockBrowsingKnowledgeBase`, `KnowledgeBaseStack` | Behind `get_browsing_behavior`. A `Retrieve` call against the personalization Knowledge Base — Titan Embeddings v2 over an S3 Vectors index — with a `customer_id` metadata filter, so one customer can never retrieve another's browsing sessions. A retrieval failure is reported to the model as "no browsing behaviour" rather than as a tool error, so a degraded Knowledge Base does not fail the conversation. |

Not used, on purpose: the **AgentCore Gateway policy engine (Cedar)** — this gateway publishes only
read tools scoped by a `customer_id` the agent controls, so there is no argument-level rule for
Cedar to enforce; the order management gateway is where that lives. Also unused: **AgentCore
Browser** (only the browser agent needs one).

### Memory, partitioned two ways

`AgentCoreShortTermMemoryRepository` splits the Spring AI conversation id on `:` into the actor and
the session it files events under. `conversationId(customerId, sessionId)` is written to match that
split exactly:

```java
static String conversationId(String customerId, String sessionId) {
    return customerId + ":" + sessionId;   // actor_id : session_id
}
```

That gives the two guarantees the tests pin down: replies within one session share a conversation,
and two customers never do — `repliesFromTheSameSessionShareAConversation` and
`separateCustomersNeverShareAConversation`.

The memory resource itself (`CustomerSupportAssistantStack`) also carries semantic, user-preference
and summary strategies that distill events into long-term namespaces. This agent only writes and
reads short term events; the strategies and the long-term retrieval on top of them are the
supervisor's.

## The invocation contract

```jsonc
// request — the supervisor's SubAgentTool payload
{ "query": "What products would you recommend based on my browsing history?",
  "customer_id": "cust003",
  "session_id": "<supervisor session>-personalization",
  "jwt_token": "eyJ…" }

// response
{ "response": "RECOMMENDATIONS: … Customer Profile: … Browsing Insights: … Confidence: 0.8" }
```

Unlike the order management agent, **`customer_id` and `session_id` are both required**. Missing
either is answered immediately:

| Missing | Answer |
| --- | --- |
| `session_id` | `Error: session_id is required for personalization agent` |
| `customer_id` | `Error: customer_id is required for personalization agent` |
| any token | `Error: No Authorization header found. Cannot authenticate with Gateway.` |
| anything else | prefixed `Unable to answer the personalization request: ` |

The token is looked for in the `Authorization` header first and in the payload's `jwt_token`
second. The fallback exists because the runtime only forwards the header while it sits on the
runtime's allowlist, and a redeploy can drop that — the supervisor repeats the token in the payload
for exactly this case (`fallsBackToTheTokenInThePayloadWhenTheHeaderWasStripped`).

(Separately: the runtime's own `X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` header must be at
least 33 characters, or the invocation is rejected with a 400 before the container sees it.)

### The tools the gateway publishes

| Tool | Arguments | Backed by | Source of truth |
| --- | --- | --- | --- |
| `get_profile` | `customer_id` | `CustomerDatabaseHandler` | Static demo profiles — age, gender, income, location, marital status, preferred category, price range, preferred brand, loyalty tier |
| `get_similar_insights` | `customer_id` | `CustomerDatabaseHandler` | The same dataset, matched on category, price range or loyalty tier; returns up to five *other* customers |
| `get_browsing_behavior` | `customer_id`, `limit` | `BrowsingKbHandler` | Bedrock Knowledge Base `Retrieve`, filtered to that customer |

Ten sample customers (`cust001`–`cust010`) live in memory in the Lambda, so there is no database to
provision. Tool names reach the model as the gateway publishes them, except that hyphens become
underscores (`customer-database___get_profile` is shown as `customer_database___get_profile`):
Amazon Nova fails the request when it calls a tool with a hyphen in its name. The gateway is still
called by the original name. Spring AI's default generator is not used, because it would prefix the
names with the MCP client's.

### How the supervisor consumes it

`PersonalizationTool` exposes one `@Tool` method, `findCustomerPreferences(query)`. It resolves this
runtime's id from the SSM parameter the stack writes
(`PERSONALIZATION_AGENT_RUNTIME_ID_PARAM`), derives `customer_id` from the caller's token, appends
`-personalization` to the session id, and hands the answer straight back to its own model.

## Configuration

Everything is environment-overridable; the CDK stack sets the deployed values.

| Setting | Default | Notes                                                                                                                                                                                                                                   |
| --- | --- |-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `GATEWAY_ID` | unset | Set by `PersonalizationAgentStack` from the gateway custom resource. Unset means no tools at all — logged as a warning at startup, and every request then fails with `GATEWAY_ID environment variable not set`.                         |
| `AGENTCORE_MEMORY_MEMORYID` | *absent* | Relaxed binding of `agentcore.memory.memory-id`. Deliberately **not declared** in `application.yaml` — see below. With nothing set, Spring AI's in-process repository backs the conversation, which is what a local `docker run` wants. |
| `gateway.request-timeout` | `60s` | Covers a Lambda cold start plus a Knowledge Base query, not just the call.                                                                                                                                                              |
| `gateway.connect-timeout` | `10s` | TCP/TLS only.                                                                                                                                                                                                                           |
| `BEDROCK_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model id or inference profile this agent invokes. Set by the stack from `BEDROCK_AGENT_MODEL_ID` at deploy time (see `cdk/README.md`).                                                                                              |
| `BEDROCK_PROMPT_ID` / `_VERSION` | unset / `DRAFT` | **Fatal when unset.** Set by `PersonalizationAgentStack`; the wording is not in this image. |
| `BEDROCK_GUARDRAIL_ID` / `_VERSION` | unset / `DRAFT` | With no id the advisor is not registered at all and the agent warns loudly that model calls run unguarded.                                                                                                                              |
| `AWS_REGION` | `eu-west-1` | Used for the gateway host, the guardrail and the model.                                                                                                                                                                                 |
| `spring.ai.mcp.client.enabled` | `false` | Deliberate. The starter is on the classpath for the MCP SDK and the tool callbacks, not its wiring — there is nothing to connect at startup when every session is per request.                                                          |
| `server.max-http-request-header-size` | `16KB` | See below.                                                                                                                                                                                                                              |
| `LOG_LEVEL` | `INFO` |                                                                                                                                                                                                                                         |

## Building and running

```bash
mvn test                                          # unit + context tests, no AWS calls
mvn spring-boot:run                               # needs AWS credentials, a real BEDROCK_PROMPT_ID and a real GATEWAY_ID
docker build -t personalization-agent .           # JVM image
docker build -f Dockerfile.native -t personalization-agent-native .   # GraalVM native image
```

Deployed by `PersonalizationAgentStack` as part of the usual `./scripts/deploy-infrastructure.sh`. Checked end to
end against the deployed runtime with:

```bash
./scripts/check-subagents.sh --verify-personalization
```

That check signs the test customer in, invokes the runtime for real and reads its CloudWatch logs
back to confirm it reached the gateway tools, so budget a model round trip plus ten to twenty
seconds of log propagation.

## Tests worth knowing about

- **`PersonalizationAgentControllerTest`** — the three refusals (no session, no customer, no token),
  the payload-token fallback, that the customer is named in the system prompt, the two memory
  partitioning guarantees above, that a gateway failure is *reported* rather than thrown, and that
  the invocation counter only counts authenticated turns.
- **`GatewayToolProviderTest`** — `followsTheCursorUntilTheGatewayRunsOutOfTools` is the one that
  matters. Spring AI's `SyncMcpToolCallbackProvider` calls `listTools()` once and ignores
  `nextCursor`, which would silently drop tools the moment the gateway grows past one page. Also
  covers keeping the gateway's own tool names, and normalising a bearer token that arrives with or
  without the `Bearer` scheme.
- **`GuardrailWiringTest`** — the advisor appears when an id is set and stands down cleanly when it
  is not, and that the version defaults to `DRAFT` locally while a deployed runtime gets the pinned
  numeric version.
- **`GatewayPropertiesTest`** — the base URI is built *without* the `/mcp` path, because
  `HttpClientStreamableHttpTransport` appends its own.

## Things that will bite you

**Declaring an empty `agentcore.memory.memory-id` is worse than not declaring it.** The short term
memory autoconfiguration is `@ConditionalOnProperty` on that key, and a declared-but-empty value
still satisfies the condition — the repository is then built with a blank id and startup fails with
`MemoryId cannot be null or empty`. The key is therefore absent from `application.yaml` entirely,
and the stack supplies it on the runtime as `AGENTCORE_MEMORY_MEMORYID`.

**The chat memory advisor needs its scheduler named explicitly.** `MessageChatMemoryAdvisor`'s
default scheduler lives in a static field on the `BaseAdvisor` interface, and a GraalVM native image
leaves that field null — every request then fails with "scheduler cannot be null" while the agent
still reports healthy. `Schedulers.boundedElastic()` is passed in by hand; it is the same one the
builder would have defaulted to. The conversation id has to be set too, or the advisor has no
conversation to read or write and fails the call outright.

**Tomcat's 8 KB header default.** AgentCore forwards 9–10 KB of headers on `/invocations` — its own
routing and trace headers plus the allowlisted bearer token. Tomcat answers 400 from *below* the
servlet layer, so no handler here ever sees the request, while `/ping` carries no token, stays under
8 KB and keeps returning 200. The agent reports healthy and every invocation fails. Hence 16 KB, and
hence `Http11Processor` pinned at INFO in `application.yaml` — it is the only logger that names the
cause. The cost is one stack trace for the data plane's opening TLS `ClientHello`, which this
container serves plaintext on 8080 by contract; Tomcat demotes repeats to DEBUG.

**The `Authorization` header is not forwarded by default.** `requestHeaderAllowlist: ["Authorization"]`
on the runtime is what lets the customer's token reach the container. Without it the agent falls
back to the payload's `jwt_token`, logging a warning — and if the supervisor ever stops sending it,
every request answers `NO_TOKEN_ERROR`, which looks like an auth bug in the supervisor rather than a
runtime configuration gap.

**Sessions must not be shared.** `GatewaySession` is a `record` carrying both the MCP client and its
tool callbacks precisely because the callbacks hold a reference to the client — the session has to
outlive the model call that uses them, and close with it. Hoisting the client to a singleton to save
the handshake would give every concurrent caller the first caller's authority.

**Knowledge Base metadata is upper-cased.** Browsing sessions are ingested with `customer_id` as
`CUST007`, while the rest of the system says `cust007`. `BedrockBrowsingKnowledgeBase` upper-cases
before building the retrieval filter; a filter that does not match returns zero results, which looks
exactly like a customer with no browsing history.

**OTLP metrics do not follow the traces endpoint.** The metrics registry defaults to a hardcoded
`localhost:4318/v1/metrics` that nothing listens on; left alone it logged a 23-line stack trace
13–14 times a minute — 86% of everything this runtime wrote to CloudWatch, enough to evict real
lines from any log check that reads a bounded number of events. `application.yaml` points it where
the spans already go.

**Native images need four hints.** `AgentCoreRuntimeHints` registers what Spring's AOT engine cannot
infer: the `@AgentCoreInvocation` dispatch target (without it every `POST /invocations` returns 500
while `/ping` stays green), the CGLIB proxy for the starter's method registry, two Caffeine cache
classes chosen by name at runtime, and the AWS SDK execution interceptor the AgentCore memory module
contributes through a classpath resource. Each was found by building the image and watching where it
failed. None of it affects the JVM build.
