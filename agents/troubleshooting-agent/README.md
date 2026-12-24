# Troubleshooting Agent

Talks a customer through a product problem, using **only** what a Bedrock Knowledge Base gives it,
and remembers the conversation between invocations.

The agent ships with no tools compiled into it. Every invocation opens a fresh MCP session to an
**AgentCore Gateway** *as the customer being served*, asks the gateway what tools it has, hands
those to the model for the length of that one call, and closes the session on the way out. The
gateway fronts one Java Lambda, which queries a **Bedrock Knowledge Base** of FAQs and
troubleshooting guides through the `Retrieve` API.

Two things shape the design. Troubleshooting is **iterative** — the customer comes back to say
whether a step worked — so the earlier turns have to survive between invocations, which is why this
agent keeps conversation history in **AgentCore short term memory** rather than treating each call
as self-contained. And the knowledge base is the *only* source of guidance the agent is allowed to
use: the system prompt forbids inventing repair steps, so a request that arrives without a bearer
token is answered with an error rather than asked of the model at all.

```mermaid
flowchart LR
    SUP["Supervisor agent<br/>findTroubleshootingGuidance tool"]

    subgraph RUNTIME["AgentCore Runtime · this container"]
        direction TB
        CTRL["TroubleshootingAgentController<br/>@AgentCoreInvocation"]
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
        GW["troubleshooting-gateway<br/>Cognito JWT inbound"]
    end

    GW -->|"query_knowledge_base<br/>search_troubleshooting<br/>get_faq"| L1["KbQueryLambda"]

    L1 -->|"Retrieve · vector search"| KB["Bedrock Knowledge Base<br/>Titan Embed v2 · S3 Vectors"]
    KB -->|"faqs/ prefix"| S3["S3 · faq.txt + ts_guide.txt"]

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
    participant M as AgentCore Memory
    participant P as GatewayToolProvider
    participant G as AgentCore Gateway
    participant BR as Amazon Bedrock
    participant L as KbQueryLambda
    participant KB as Knowledge Base

    SUP->>RT: POST /invocations · Bearer JWT · session id + "-troubleshoot"
    RT->>RT: validate JWT against the Cognito pool
    RT->>C: query + customer_id + session_id + jwt_token
    C->>C: no session_id, customer_id or token? answer, don't call the model
    C->>P: open(token)
    P->>G: initialize (MCP) as the customer
    P->>G: listTools, following nextCursor to the last page
    G-->>P: kb-query___query_knowledge_base · ___search_troubleshooting · ___get_faq
    C->>BR: ApplyGuardrail (INPUT)
    BR-->>C: none / GUARDRAIL_INTERVENED
    C->>M: load the last 20 messages for customerId:sessionId
    C->>BR: Converse · system prompt names the customer · tools attached
    BR-->>C: tool call, e.g. search_troubleshooting(product_name, issue_type)
    C->>G: tools/call over the same session
    G->>L: invoke the target Lambda
    L->>KB: Retrieve · vector search, top 3–5 chunks
    KB-->>L: chunks + scores + metadata
    L-->>G: { statusCode, body }
    G-->>C: tool result
    C->>BR: Converse continues to a final answer
    C->>BR: ApplyGuardrail (OUTPUT)
    C->>M: append this turn's messages
    C-->>SUP: { response }
    Note over P,G: the session closes with the try-with-resources,<br/>so nothing outlives the invocation
```

The system prompt is built per request rather than as a builder default, because it names the
customer and that changes from one invocation to the next — and it names them *twice*, which is
what stops the model following a customer id mentioned in the question itself. Failures are
*returned*, not thrown: the caller is the supervisor's model deciding what to say next, and a
message it can read beats a stack trace it cannot.

## Bedrock and AgentCore capabilities in use

| Capability | Where it appears | What it is doing here |
| --- | --- | --- |
| **AgentCore Runtime** | `TroubleshootingAgentStack`, `spring-ai-agentcore-runtime-starter` | Serverless ARM64 container with per-session isolation. Exposes `POST /invocations` and `/ping` on 8080; the invocation is an ordinary Spring bean method annotated `@AgentCoreInvocation`. `networkMode: PUBLIC`. |
| **AgentCore Gateway** | `GATEWAY_ID`, `GatewayToolProvider`, `GatewaySession` | The agent's only source of guidance. One Lambda target (`kb-query`) published as three MCP tools. Reached over MCP streamable HTTP at `https://{id}.gateway.bedrock-agentcore.{region}.amazonaws.com/mcp`. A session is opened **per invocation**, never shared. |
| **AgentCore Memory — short term** | `spring-ai-agentcore-memory`, `AGENTCORE_MEMORY_MEMORYID`, `MessageChatMemoryAdvisor` | Conversation history survives across invocations of this runtime. Turns are stored as events on the shared `customer_support_memory` resource under a `customerId:sessionId` key, and a 20-message window is handed back to the model. The supervisor appends `-troubleshoot` to its own session id before invoking, so this agent's history sits in its own namespace. **Only** short term: no retrieval config is set on the session, so nothing is ever recalled from long term memory. |
| **AgentCore Identity** | `customJwtAuthorizer` on both runtime and gateway; `requestHeaderAllowlist: [Authorization]` | Inbound *and* outbound. The runtime validates the customer's Cognito JWT before the container sees the request; the allowlist is what lets the token itself through. The agent then **relays that same token** to the gateway, so the gateway authorizes as the customer rather than as the runtime's execution role. |
| **AgentCore Observability** | `AGENT_OBSERVABILITY_ENABLED`, `UNIFIED_TRACES_DESTINATION_ENABLED`, `ObservabilityDelivery.forGateway`, `management.*` in `application.yaml` | Spring AI's Micrometer observations (`gen_ai.*` spans, token usage) bridged onto OpenTelemetry and exported over OTLP to the collector the runtime provides. Sampling is 1.0. `custom.agent.invocations` counts authenticated turns. The gateway gets its own log and span delivery — without it the trace jumps from agent to tool result with nothing explaining the gateway hop. |
| **Bedrock Converse** | `spring-ai-starter-model-bedrock-converse` | `eu.amazon.nova-pro-v1:0`, 8192 max tokens, with tool calling. The model decides which knowledge base tool to call and with what search terms. |
| **Bedrock Prompt Management** | `BedrockSystemPromptTemplate`, `TroubleshootingSystemPrompt` in the CDK app | The agent's instructions are not in this image. `GetPrompt` is called once at startup against a pinned version. The `{{customer}}` placeholder is substituted here per request, because Bedrock only expands variables for callers that invoke a prompt by ARN. A missing prompt is **fatal**: the agent refuses to start. |
| **Bedrock Guardrails** | `GuardrailAdvisor`, `GuardrailConfiguration` | `ApplyGuardrail` called out of band — on the customer's prompt before the model sees it, and on the finished answer before the caller does. Spring AI's Converse model has no guardrail plumbing of its own. Registered through a `ChatClientCustomizer`, so no call site has to remember it, and ordered ahead of the memory advisor so it screens the customer's own words. Fails **closed**: an unreachable guardrail aborts the turn rather than quietly running unguarded. |
| **Bedrock Knowledge Bases** | `TroubleshootingKB` in `KnowledgeBaseStack`, `BedrockTroubleshootingKnowledgeBase` | The source of truth. FAQs and troubleshooting guides from `knowledge-base-data/faqs` are ingested from S3, embedded with **Titan Embed Text v2** (1024 dimensions, cosine) and stored in an **S3 Vectors** index. The Lambda queries it with the `Retrieve` API — vector search only, no `RetrieveAndGenerate`, so the agent's own model does the synthesis and the guardrail sees the finished answer. |

Not used, on purpose: **AgentCore Gateway policy engine (Cedar)** — the order-management gateway
attaches one, this stack declares no `Policies` and so gets no engine, because a knowledge base
read has no per-customer arguments to authorize; **AgentCore Browser** (only the browser agent
needs one); and **AgentCore Memory long term strategies** — the shared resource carries fact,
preference and summary strategies, but this agent sets no retrieval config, so it writes events and
reads only its own window back.

### Two safety layers, doing different jobs

- The **Bedrock Guardrail** judges *natural language* — the customer's prompt and the model's
  answer — inside this container, before and after the model call. It denies refund and
  payment fraud, and blocks card numbers, the harmful-content categories and prompt attacks.
- The **system prompt constraints** are what stop the model inventing repair steps: *"Only use
  information retrieved from the knowledge base tools"*, *"NEVER invent troubleshooting steps"*.
  That is advice, not enforcement — which is exactly why the no-token path answers with an error
  instead of letting the model try unaided. There is nothing worth asking it without the tools.

## The invocation contract

```jsonc
// request — the supervisor's SubAgentTool payload
{ "query": "My headphones won't pair with my phone",
  "customer_id": "cust001",
  "session_id": "the caller's conversation id + \"-troubleshoot\"",
  "jwt_token": "the customer's bearer token, repeated" }

// response
{ "response": "TROUBLESHOOTING STEPS: 1. Turn Bluetooth off and on … CONFIDENCE: 0.8 …" }
```

Unlike the order-management agent, **all three of `query`, `customer_id` and `session_id` are
load-bearing** and there are no defaults. A missing `session_id` cannot be partitioned in memory
and a missing `customer_id` leaves the gateway tools with no one to look up, so each is answered
with its own error:

| Missing | Response |
| --- | --- |
| `session_id` | `Error: session_id is required for troubleshooting agent` |
| `customer_id` | `Error: customer_id is required for troubleshooting agent` |
| bearer token | `Error: No Authorization header found. Cannot authenticate with Gateway.` |

Every other failure comes back prefixed `Unable to answer the troubleshooting request: `. The token
is read from the `Authorization` header first and falls back to `jwt_token` in the payload, which
covers the case where a redeploy has dropped the header from the runtime's allowlist.

(Separately: the runtime's own `X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` header must be at
least 33 characters, or the invocation is rejected with a 400 before the container sees it.)

### The tools the gateway publishes

The gateway prefixes each tool with its target name, giving `kb-query___query_knowledge_base`, and
the Lambda strips the prefix back off before dispatching. The model is shown
`kb_query___query_knowledge_base` instead, because Amazon Nova fails the request when it calls a tool
with a hyphen in its name; the agent still calls the gateway by the original name.

| Tool | Arguments | Returns |
| --- | --- | --- |
| `query_knowledge_base` | `query`, `max_results` (default 5) | Raw chunks with scores and metadata, for the agent to interpret itself |
| `search_troubleshooting` | `product_name`, `issue_type` | A prose guide assembled from the top 3 chunks |
| `get_faq` | `product_name` | FAQ prose assembled from the top 5 chunks |

The two guided tools answer in prose, so a retrieval failure comes back as *part of the answer*
(`200` with an error sentence) rather than as a tool error that would abort the conversation.
`query_knowledge_base` is the raw one and lets the failure through as a tool error, so a
misconfigured knowledge base is visible instead of looking like an empty result set.

### How the supervisor consumes it

`TroubleshootingTool` exposes one `@Tool` method, `findTroubleshootingGuidance(query)`. It resolves
this runtime's id from the SSM parameter the stack writes
(`/CustomerSupportAssistantStack/troubleshooting-agent/runtime-id`, passed as
`TROUBLESHOOTING_AGENT_RUNTIME_ID_PARAM`), appends `-troubleshoot` to its own session id, and hands
the answer straight back to its own model.

## Configuration

Everything is environment-overridable; the CDK stack sets the deployed values.

| Setting | Default | Notes                                                                                                                                                                                                                                   |
| --- | --- |-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `GATEWAY_ID` | unset | Set by `TroubleshootingAgentStack` from the gateway custom resource. Unset means no tools at all — logged as a warning at startup, and every request then fails with `GATEWAY_ID environment variable not set`.                         |
| `AGENTCORE_MEMORY_MEMORYID` | *absent* | Relaxed binding of `agentcore.memory.memory-id`. Deliberately **not declared** in `application.yaml` — see below. With nothing set, Spring AI's in-process repository backs the conversation, which is what a local `docker run` wants. |
| `gateway.request-timeout` | `60s` | Covers a Lambda cold start and the knowledge base retrieval behind it, not just the call.                                                                                                                                               |
| `gateway.connect-timeout` | `10s` | TCP/TLS only.                                                                                                                                                                                                                           |
| `BEDROCK_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model id or inference profile this agent invokes. Set by the stack from `BEDROCK_AGENT_MODEL_ID` at deploy time (see `cdk/README.md`).                                                                                              |
| `BEDROCK_PROMPT_ID` / `_VERSION` | unset / `DRAFT` | **Fatal when unset.** Set by `TroubleshootingAgentStack`; the wording is not in this image. |
| `BEDROCK_GUARDRAIL_ID` / `_VERSION` | unset / `DRAFT` | With no id the advisor is not registered at all and the agent warns loudly that model calls run unguarded.                                                                                                                              |
| `AWS_REGION` | `eu-west-1` | Used for the gateway host, the guardrail and the model.                                                                                                                                                                                 |
| `spring.ai.mcp.client.enabled` | `false` | Deliberate. The starter is on the classpath for the MCP SDK and the tool callbacks, not its wiring — there is nothing to connect at startup when every session is per request.                                                          |
| `server.max-http-request-header-size` | `16KB` | See below.                                                                                                                                                                                                                              |
| `LOG_LEVEL` | `INFO` |                                                                                                                                                                                                                                         |

The knowledge base id itself is **not** on this runtime: it is set on `KbQueryLambda` as
`KNOWLEDGE_BASE_ID`, which is the only thing that talks to Bedrock's `Retrieve` API. The agent
reaches it only through the gateway.

## Building and running

```bash
mvn test                                          # unit + context tests, no AWS calls
mvn spring-boot:run                               # needs AWS credentials, a real BEDROCK_PROMPT_ID and a real GATEWAY_ID
docker build -t troubleshooting-agent .           # JVM image
docker build -f Dockerfile.native -t troubleshooting-agent-native .   # GraalVM native image
```

Deployed by `TroubleshootingAgentStack` as part of the usual `./scripts/deploy-infrastructure.sh`.
Checked end to end against the deployed runtime with:

```bash
./scripts/check-subagents.sh --verify-troubleshooting
```

That check signs the test customer in, invokes the runtime for real and reads its CloudWatch logs
back, so budget a model round trip plus ten to twenty seconds of log propagation.

## Tests worth knowing about

- **`TroubleshootingAgentControllerTest`** — the three refusals (no session, no customer, no
  token), the payload-token fallback, that the customer is named in the system prompt, and the two memory
  partitioning properties: replies from the same session share a conversation, separate customers
  never do. Also that a gateway failure is *reported* rather than thrown, and that the invocation
  counter only counts authenticated turns.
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
still satisfies the condition — the repository is built with a blank id and startup fails with
`MemoryId cannot be null or empty`. The key is therefore absent from `application.yaml` entirely,
and the stack supplies it on the runtime as `AGENTCORE_MEMORY_MEMORYID`.

**The chat memory advisor needs its scheduler named explicitly.** `MessageChatMemoryAdvisor`'s
default lives in a static field on the `BaseAdvisor` interface, and a GraalVM native image leaves
that field null — every request then fails with `scheduler cannot be null` while `/ping` keeps the
agent looking healthy. `Schedulers.boundedElastic()` is passed in by hand for that reason, and the
`ChatMemory.CONVERSATION_ID` param is set for the related reason that without it the advisor has no
conversation to read or write and fails the call outright.

**Tomcat's 8 KB header default.** AgentCore forwards 9–10 KB of headers on `/invocations` — its own
routing and trace headers plus the allowlisted bearer token. Tomcat answers 400 from *below* the
servlet layer, so no handler here ever sees the request, while `/ping` carries no token, stays under
8 KB and keeps returning 200. The agent reports healthy and every invocation fails. Hence 16 KB, and
hence `Http11Processor` pinned at INFO — it is the only logger that names the cause. The cost is one
stack trace for the data plane's opening TLS `ClientHello`, which this container serves plaintext on
8080 by contract; Tomcat demotes repeats to DEBUG.

**The `Authorization` header is not forwarded by default.** `requestHeaderAllowlist: ["Authorization"]`
on the runtime is what lets the customer's token reach the container. The `jwt_token` payload
fallback exists because a redeploy can silently drop that allowlist entry — without either, the
agent sees no token, cannot open a gateway session, and answers `NO_TOKEN_ERROR` on every request.

**Sessions must not be shared.** `GatewaySession` is a `record` carrying both the MCP client and its
tool callbacks precisely because the callbacks hold a reference to the client — the session has to
outlive the model call that uses them, and close with it. Hoisting the client to a singleton to save
the handshake would give every concurrent caller the first caller's authority.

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
