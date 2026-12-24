# Order Management Agent

Answers order tracking, returns and inventory questions for **one customer at a time**, using
tools it does not own.

The agent ships with no tools compiled into it. Every invocation opens a fresh MCP session to an
**AgentCore Gateway** *as the customer being served*, asks the gateway what tools it has, hands
those to the model for the length of that one call, and closes the session on the way out. The
gateway fronts two Java Lambdas — orders and inventory — and authorizes every individual tool call
through a Cedar policy engine before either Lambda is reached.

That per-request session is the whole design. The supervisor invokes this runtime for different
customers concurrently, and the gateway authorizes against the bearer token the session was opened
with, so one shared long-lived client would hand every caller the first caller's authority.

```mermaid
flowchart LR
    SUP["Supervisor agent<br/>findOrderDetails tool"]

    subgraph RUNTIME["AgentCore Runtime · this container"]
        direction TB
        CTRL["OrderManagementAgentController<br/>@AgentCoreInvocation"]
        GUARD["GuardrailAdvisor"]
        CHAT["Spring AI ChatClient"]
        PROV["GatewayToolProvider<br/>opens one MCP session per call"]
        CTRL --> GUARD --> CHAT
        CTRL -->|"Bearer token"| PROV
        PROV -->|"tool callbacks"| CHAT
    end

    SUP -->|"POST /invocations<br/>Bearer JWT + customer_id + session_id"| CTRL
    CTRL -->|"{ response }"| SUP

    GUARD -->|"ApplyGuardrail<br/>input and output"| GR["Bedrock Guardrail"]
    CHAT -->|"Converse + tool calling"| MODEL["Amazon Nova Pro"]

    PROV -->|"MCP streamable HTTP<br/>customer's token relayed"| GW

    subgraph GWBOX["AgentCore Gateway"]
        GW["order-management-gateway<br/>Cognito JWT inbound"]
        CEDAR{{"AgentCore Policy · Cedar<br/>ENFORCE"}}
        GW --> CEDAR
    end

    CEDAR -->|"get_orders<br/>get_orders_summary"| L1["OrdersLambda"]
    CEDAR -->|"get_inventory<br/>get_inventory_summary"| L2["InventoryLambda"]
    CEDAR -.->|"forbid: 'apple watch'"| X(["denied"])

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
    participant BR as Amazon Bedrock
    participant L as Orders / Inventory Lambda

    SUP->>RT: POST /invocations · Bearer JWT
    RT->>RT: validate JWT against the Cognito pool
    RT->>C: query + customer_id + session_id
    C->>C: no Authorization header? answer, don't call the model
    C->>P: open(token)
    P->>G: initialize (MCP) as the customer
    P->>G: listTools, following nextCursor to the last page
    G-->>P: get_orders · get_orders_summary · get_inventory · get_inventory_summary
    C->>BR: ApplyGuardrail (INPUT)
    BR-->>C: none / GUARDRAIL_INTERVENED
    C->>BR: Converse · system prompt names the customer · tools attached
    BR-->>C: tool call, e.g. get_orders(customer_id)
    C->>G: tools/call over the same session
    G->>G: Cedar evaluates the arguments the model passed
    G->>L: invoke target Lambda
    L-->>G: { data, count }
    G-->>C: tool result
    C->>BR: Converse continues to a final answer
    C->>BR: ApplyGuardrail (OUTPUT)
    C-->>SUP: { response }
    Note over P,G: the session closes with the try-with-resources,<br/>so nothing outlives the invocation
```

The system prompt is built per request rather than as a builder default, because it names the
customer and that changes from one invocation to the next. Failures are *returned*, not thrown —
the caller is the supervisor's model deciding what to say next, and a message it can read beats a
stack trace it cannot.

## Bedrock and AgentCore capabilities in use

| Capability | Where it appears | What it is doing here |
| --- | --- | --- |
| **AgentCore Runtime** | `OrderManagementAgentStack`, `spring-ai-agentcore-runtime-starter` | Serverless ARM64 container with per-session isolation. Exposes `POST /invocations` and `/ping` on 8080; the invocation is an ordinary Spring bean method annotated `@AgentCoreInvocation`. `networkMode: PUBLIC`. |
| **AgentCore Gateway** | `GATEWAY_ID`, `GatewayToolProvider`, `GatewaySession` | The agent's only source of data. Two Lambda targets (`orders`, `inventory`) published as four MCP tools. Reached over MCP streamable HTTP at `https://{id}.gateway.bedrock-agentcore.{region}.amazonaws.com/mcp`. A session is opened **per invocation**, never shared. |
| **AgentCore Gateway — Policy engine (Cedar)** | `BLOCK_PRODUCT_POLICY` / `ALLOW_CUSTOMERS_POLICY` in the stack, mode `ENFORCE` | Authorizes every tool call against the arguments the *model* passed, arriving as `context.input`. A baseline `permit` keeps customers working (Cedar is default-deny, so without it the gateway refuses everything), and a `forbid` bars any tool — including ones not written yet — from being called about "apple watch". |
| **AgentCore Identity** | `customJwtAuthorizer` on both runtime and gateway; `requestHeaderAllowlist: [Authorization]` | Inbound *and* outbound. The runtime validates the customer's Cognito JWT before the container sees the request; the allowlist is what lets the token itself through. The agent then **relays that same token** to the gateway, so the gateway authorizes as the customer rather than as the runtime's execution role. |
| **AgentCore Observability** | `AGENT_OBSERVABILITY_ENABLED`, `UNIFIED_TRACES_DESTINATION_ENABLED`, `ObservabilityDelivery.forGateway`, `management.*` in `application.yaml` | Spring AI's Micrometer observations (`gen_ai.*` spans, token usage) bridged onto OpenTelemetry and exported over OTLP to the collector the runtime provides. Sampling is 1.0. `custom.agent.invocations` counts authenticated turns. The gateway gets its own log and span delivery — without it the trace jumps from agent to tool result with nothing explaining the gateway hop. |
| **Bedrock Converse** | `spring-ai-starter-model-bedrock-converse` | `eu.amazon.nova-pro-v1:0`, 8192 max tokens, with tool calling. The model decides which gateway tools to call and with what filters. |
| **Bedrock Prompt Management** | `BedrockSystemPromptTemplate`, `OrderManagementSystemPrompt` in the CDK app | The agent's instructions are not in this image. `GetPrompt` is called once at startup against a pinned version. The `{{customer}}` placeholder is substituted here per request, because Bedrock only expands variables for callers that invoke a prompt by ARN. A missing prompt is **fatal**: the agent refuses to start. |
| **Bedrock Guardrails** | `GuardrailAdvisor`, `GuardrailConfiguration` | `ApplyGuardrail` called out of band — on the customer's prompt before the model sees it, and on the finished answer before the caller does. Spring AI's Converse model has no guardrail plumbing of its own. Registered through a `ChatClientCustomizer`, so no call site has to remember it. Fails **closed**: an unreachable guardrail aborts the turn rather than quietly running unguarded. |

Not used, on purpose: **AgentCore Memory** (each invocation is self-contained; the supervisor owns
the conversation), **AgentCore Browser** (only the browser agent needs one), and **Knowledge Bases**
(the gateway tools *are* the source of truth).

### Two guardrails, doing different jobs

Worth keeping straight, because they look similar and are not:

- The **Bedrock Guardrail** judges *natural language* — the customer's prompt and the model's
  answer — inside this container, before and after the model call.
- The **Cedar policy engine** judges *structured tool arguments* at the gateway, after the model
  has already decided to call something. It is the only thing that can stop a tool call, and it
  runs whether or not the agent asking is this one.

The product block lives in Cedar rather than in the prompt for exactly that reason: a prompt
instruction is advice, a Cedar `forbid` is enforcement.

## The invocation contract

```jsonc
// request — the supervisor's SubAgentTool payload
{ "query": "Where is my order?",
  "customer_id": "cust001",
  "session_id": "the caller's conversation id" }

// response
{ "response": "Order o001 (zensound wireless headphones) was delivered on 10/30/24 … " }
```

Only `query` is really load-bearing. A missing `customer_id` falls back to `unknown` in the system
prompt rather than failing, and `session_id` is used to frame the question consistently — both are
prefixed onto the user message by `conversationContext`.

A request that carries **no `Authorization` header** is answered immediately with
`Error: No Authorization header found. Cannot authenticate with Gateway.` — the gateway is the only
data this agent has, and there is nothing worth asking the model without it. Every other failure
comes back prefixed `Unable to answer the order management request: `.

(Separately: the runtime's own `X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` header must be at
least 33 characters, or the invocation is rejected with a 400 before the container sees it.)

### The tools the gateway publishes

| Tool | Filters | Backed by |
| --- | --- | --- |
| `get_orders` | `customer_id`, `order_id`, `order_status`, `shipping_status`, `return_status`, `limit` | `OrdersHandler` |
| `get_orders_summary` | — | `OrdersHandler` |
| `get_inventory` | `product_id`, `product_name`, `category`, `in_stock`, `low_stock`, `limit` | `InventoryHandler` |
| `get_inventory_summary` | — | `InventoryHandler` |

Both Lambdas serve static in-memory demo data — ten orders, fifteen inventory items — so there is
no database to provision. Tool names are passed to the model exactly as the gateway publishes them;
Spring AI's default generator would prefix them with the MCP client's name, and the system prompt
names them unprefixed.

### How the supervisor consumes it

`OrderManagementTool` exposes one `@Tool` method, `findOrderDetails(query)`. It resolves this
runtime's id from the SSM parameter the stack writes (`ORDER_MANAGEMENT_AGENT_RUNTIME_ID_PARAM`),
and hands the answer straight back to its own model.

## Configuration

Everything is environment-overridable; the CDK stack sets the deployed values.

| Setting | Default | Notes                                                                                                                                                                                                           |
| --- | --- |-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `GATEWAY_ID` | unset | Set by `OrderManagementAgentStack` from the gateway custom resource. Unset means no tools at all — logged as a warning at startup, and every request then fails with `GATEWAY_ID environment variable not set`. |
| `gateway.request-timeout` | `60s` | Covers a Lambda cold start behind the gateway, not just the call.                                                                                                                                               |
| `gateway.connect-timeout` | `10s` | TCP/TLS only.                                                                                                                                                                                                   |
| `BEDROCK_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model id or inference profile this agent invokes. Set by the stack from `BEDROCK_AGENT_MODEL_ID` at deploy time (see `cdk/README.md`).                                                                      |
| `BEDROCK_PROMPT_ID` / `_VERSION` | unset / `DRAFT` | **Fatal when unset.** Set by `OrderManagementAgentStack`; the wording is not in this image. |
| `BEDROCK_GUARDRAIL_ID` / `_VERSION` | unset / `DRAFT` | With no id the advisor is not registered at all and the agent warns loudly that model calls run unguarded.                                                                                                      |
| `AWS_REGION` | `eu-west-1` | Used for the gateway host, the guardrail and the model.                                                                                                                                                         |
| `spring.ai.mcp.client.enabled` | `false` | Deliberate. The starter is on the classpath for the MCP SDK and the tool callbacks, not its wiring — there is nothing to connect at startup when every session is per request.                                  |
| `server.max-http-request-header-size` | `16KB` | See below.                                                                                                                                                                                                      |
| `LOG_LEVEL` | `INFO` |                                                                                                                                                                                                                 |

## Building and running

```bash
mvn test                                          # unit + context tests, no AWS calls
mvn spring-boot:run                               # needs AWS credentials, a real BEDROCK_PROMPT_ID and a real GATEWAY_ID
docker build -t order-management-agent .          # JVM image
docker build -f Dockerfile.native -t order-management-agent-native .   # GraalVM native image
```

Deployed by `OrderManagementAgentStack` as part of the usual `./scripts/deploy-infrastructure.sh`. Checked end to
end against the deployed runtime with:

```bash
./scripts/check-subagents.sh --verify-order-management
```

That check signs the test customer in, invokes the runtime for real and reads its CloudWatch logs
back, so budget a model round trip plus ten to twenty seconds of log propagation.

## Tests worth knowing about

- **`GatewayToolProviderTest`** — `followsTheCursorUntilTheGatewayRunsOutOfTools` is the one that
  matters. Spring AI's `SyncMcpToolCallbackProvider` calls `listTools()` once and ignores
  `nextCursor`, which would silently drop tools the moment the gateway grows past one page. Also
  covers keeping the gateway's own tool names, and normalising a bearer token that arrives with or
  without the `Bearer` scheme.
- **`OrderManagementAgentControllerTest`** — the no-token refusal, that the customer is named in
  both the system prompt and the query, the `unknown` fallback, that a gateway failure is *reported*
  rather than thrown, and that the invocation counter only counts authenticated turns.
- **`GuardrailWiringTest`** — the advisor appears when an id is set and stands down cleanly when it
  is not, and that the version defaults to `DRAFT` locally while a deployed runtime gets the pinned
  numeric version.
- **`GatewayPropertiesTest`** — the base URI is built *without* the `/mcp` path, because
  `HttpClientStreamableHttpTransport` appends its own.

## Things that will bite you

**Tomcat's 8 KB header default.** AgentCore forwards 9–10 KB of headers on `/invocations` — its own
routing and trace headers plus the allowlisted bearer token. Tomcat answers 400 from *below* the
servlet layer, so no handler here ever sees the request, while `/ping` carries no token, stays under
8 KB and keeps returning 200. The agent reports healthy and every invocation fails. Hence 16 KB, and
hence `Http11Processor` pinned at INFO in `logback`/`application.yaml` — it is the only logger that
names the cause. The cost is one stack trace for the data plane's opening TLS `ClientHello`, which
this container serves plaintext on 8080 by contract; Tomcat demotes repeats to DEBUG.

**The `Authorization` header is not forwarded by default.** `requestHeaderAllowlist: ["Authorization"]`
on the runtime is what lets the customer's token reach the container. Without it the agent sees no
token, cannot open a gateway session, and answers `NO_TOKEN_ERROR` on every request — which looks
like an auth bug in the supervisor rather than a runtime configuration gap.

**Cedar cannot fold case.** `like` supports only `*` — no character classes — and the language has
no lowercasing function, so the blocked-product policy enumerates four spellings. `APple watch`
would get through, and nothing downstream re-checks. The inventory Lambda lowercases before
matching, so the policy is the only place casing is reasoned about.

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
