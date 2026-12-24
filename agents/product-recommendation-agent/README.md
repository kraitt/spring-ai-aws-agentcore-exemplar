# Product Recommendation Agent

Recommends technology products by blending **sponsored placements** with **organic, data-driven
picks** — from two catalogues it does not own, and with nothing remembered between calls.

The agent ships with no tools compiled into it. Every invocation opens fresh MCP sessions to **two
AgentCore Gateways** *as the customer being served*, asks each what tools it has, hands all of them
to the model for the length of that one call, and closes both sessions on the way out. Each gateway
fronts one Java Lambda holding an in-memory catalogue: paid placements on one side, ratings, sales
and popularity on the other.

Two things separate it from the other sub-agents in this repo. It is **stateless** — no AgentCore
Memory, no conversation history; a product search is answered from the catalogues each time. And it
**deliberately does not name the customer to the model**: anything personal reaches the supervisor
through the personalization agent instead, and naming them here would invite the model to invent
preferences it has no tool to look up.

```mermaid
flowchart LR
    SUP["Supervisor agent<br/>findProductRecommendations tool"]

    subgraph RUNTIME["AgentCore Runtime · this container"]
        direction TB
        CTRL["ProductRecommendationAgentController<br/>@AgentCoreInvocation"]
        GUARD["GuardrailAdvisor"]
        CHAT["Spring AI ChatClient"]
        PROV["GatewayToolProvider<br/>opens two MCP sessions per call"]
        CTRL --> GUARD --> CHAT
        CTRL -->|"Bearer token"| PROV
        PROV -->|"tool callbacks"| CHAT
    end

    SUP -->|"POST /invocations<br/>Bearer JWT + customer_id + session_id"| CTRL
    CTRL -->|"{ response }"| SUP

    GUARD -->|"ApplyGuardrail<br/>input and output"| GR["Bedrock Guardrail"]
    CHAT -->|"Converse + tool calling"| MODEL["Amazon Nova Pro"]

    PROV -->|"MCP streamable HTTP<br/>customer's token relayed"| GW1
    PROV -->|"MCP streamable HTTP<br/>customer's token relayed"| GW2

    subgraph GWBOX["AgentCore Gateways · one per catalogue"]
        GW1["sponsored-products-gw<br/>Cognito JWT inbound"]
        GW2["organic-products-gw<br/>Cognito JWT inbound"]
    end

    GW1 -->|"get_top_rated_sponsored<br/>get_highest_priority_sponsored<br/>get_sponsored_by_tier"| L1["SponsoredProductsLambda<br/>20 paid placements"]
    GW2 -->|"get_top_rated_organic<br/>get_best_sellers<br/>get_most_popular"| L2["OrganicProductsLambda<br/>25 catalogue rows"]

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
    participant GS as Sponsored Gateway
    participant GO as Organic Gateway
    participant BR as Amazon Bedrock
    participant L as Products Lambda

    SUP->>RT: POST /invocations · Bearer JWT
    RT->>RT: validate JWT against the Cognito pool
    RT->>C: query + customer_id + session_id
    C->>C: no customer_id, no session_id or no token? answer, don't call the model
    C->>P: open(token)
    P->>GS: initialize (MCP) as the customer
    P->>GS: listTools, following nextCursor to the last page
    GS-->>P: get_top_rated_sponsored · get_highest_priority_sponsored · get_sponsored_by_tier
    P->>GO: initialize (MCP) as the customer
    P->>GO: listTools, following nextCursor to the last page
    GO-->>P: get_top_rated_organic · get_best_sellers · get_most_popular
    C->>BR: ApplyGuardrail (INPUT)
    BR-->>C: none / GUARDRAIL_INTERVENED
    C->>BR: Converse · blending prompt · all six tools attached
    BR-->>C: tool calls, e.g. get_best_sellers(category="laptop")
    C->>GO: tools/call over the same session
    GO->>L: invoke target Lambda
    L-->>GO: ranked catalogue rows
    GO-->>C: tool result
    C->>BR: Converse continues to a final answer
    C->>BR: ApplyGuardrail (OUTPUT)
    C-->>SUP: { response }
    Note over P,GO: both sessions close with the try-with-resources,<br/>so nothing outlives the invocation
```

The per-request session is the whole design. The supervisor invokes this runtime for different
customers concurrently, and the gateways authorize against the bearer token the session was opened
with, so one shared long-lived client would hand every caller the first caller's authority.

Both gateways are opened **together**, in one `GatewaySession`. The agent's answer blends the two
catalogues; a session holding only half of them would let the model quietly recommend sponsored
products alone. If either gateway fails to open, the clients already connected are closed and the
original failure is the one that surfaces.

Failures are *returned*, not thrown — the caller is the supervisor's model deciding what to say
next, and a message it can read beats a stack trace it cannot.

## Bedrock and AgentCore capabilities in use

| Capability | Where it appears | What it is doing here |
| --- | --- | --- |
| **AgentCore Runtime** | `ProductRecommendationAgentStack`, `spring-ai-agentcore-runtime-starter` | Serverless ARM64 container with per-session isolation. Exposes `POST /invocations` and `/ping` on 8080; the invocation is an ordinary Spring bean method annotated `@AgentCoreInvocation`. `networkMode: PUBLIC`. The runtime id is written to SSM for supervisor discovery. |
| **AgentCore Gateway ×2** | `SPONSORED_GATEWAY_ID`, `ORGANIC_GATEWAY_ID`, `GatewayToolProvider`, `GatewaySession` | The agent's only source of data. **Two** gateways — `sponsored-products-gw` and `organic-products-gw` — one Lambda target each, three MCP tools each. Sponsored and organic stay on separate gateways so paid placements and data-driven recommendations remain independently deployable. Reached over MCP streamable HTTP at `https://{id}.gateway.bedrock-agentcore.{region}.amazonaws.com/mcp`. Sessions are opened **per invocation**, never shared. |
| **AgentCore Identity** | `customJwtAuthorizer` on the runtime and on both gateways; `requestHeaderAllowlist: [Authorization]` | Inbound *and* outbound. The runtime validates the customer's Cognito JWT before the container sees the request; the allowlist is what lets the token itself through. The agent then **relays that same token** to both gateways, so each authorizes as the customer rather than as the runtime's execution role. |
| **AgentCore Observability** | `AGENT_OBSERVABILITY_ENABLED`, `UNIFIED_TRACES_DESTINATION_ENABLED`, `ObservabilityDelivery.forGateway` ×2, `management.*` in `application.yaml` | Spring AI's Micrometer observations (`gen_ai.*` spans, token usage) bridged onto OpenTelemetry and exported over OTLP to the collector the runtime provides. Sampling is 1.0. `custom.agent.invocations` (tagged `agent=product-recommendation-agent`) counts authenticated turns. **Both** gateways get their own log and span delivery — without it the trace jumps from agent to tool result with nothing explaining the gateway hop. |
| **Bedrock Converse** | `spring-ai-starter-model-bedrock-converse` | `eu.amazon.nova-pro-v1:0`, 8192 max tokens, with tool calling. The model picks which of the six gateway tools to call, in what order, and how to mix the two result sets. |
| **Bedrock Prompt Management** | `BedrockSystemPrompt`, `ProductRecommendationSystemPrompt` in the CDK app | The agent's instructions are not in this image. `GetPrompt` is called once at startup against a pinned version. It names no customer, so the text is sent as it is, and a prompt containing a `{{variable}}` is refused. A missing prompt is **fatal**: the agent refuses to start. |
| **Bedrock Guardrails** | `GuardrailAdvisor`, `GuardrailConfiguration` | `ApplyGuardrail` called out of band — on the customer's prompt before the model sees it, and on the finished answer before the caller does. Spring AI's Converse model has no guardrail plumbing of its own. Registered through a `ChatClientCustomizer`, so no call site has to remember it, and ordered at `HIGHEST_PRECEDENCE + 100` so it screens the customer's own words rather than a tool-calling round. Fails **closed**: an unreachable guardrail aborts the turn rather than quietly running unguarded. |
| **AWS Lambda behind the gateways** | `SponsoredProductsHandler`, `OrganicProductsHandler` | Java 25 managed runtime. Each reads the invoked tool from `bedrockAgentCoreToolName` in the client context, strips the `{target}___` prefix the gateway adds, and serves from an in-memory catalogue — no database to provision. |

Not used, on purpose:

- **AgentCore Memory** — this agent is stateless by design. No `AGENTCORE_MEMORY_MEMORYID` is set on
  the runtime, and a product search is answered from the catalogues each time. Conversation history
  belongs to the supervisor and to the personalization agent.
- **AgentCore Gateway policy engine (Cedar)** — these gateways publish only read tools over a public
  product catalogue, with no customer-scoped argument for Cedar to enforce. The order management
  gateway is where that lives.
- **AgentCore Browser** (only the browser agent needs one) and **Bedrock Knowledge Bases** (the
  personalization and troubleshooting agents).

## The invocation contract

```jsonc
// request — the supervisor's SubAgentTool payload
{ "query": "Recommend me a laptop under £1500",
  "customer_id": "cust003",
  "session_id": "<supervisor session>-product",
  "jwt_token": "eyJ…" }

// response
{ "response": "Here are five recommendations … (2 sponsored, clearly marked) … Tools used: …" }
```

`customer_id` and `session_id` are both **required**, and both are refused before the model is
called:

| Missing | Answer |
| --- | --- |
| `customer_id` | `Error: customer_id is required for product recommendation agent` |
| `session_id` | `Error: session_id is required for product recommendation agent` |
| `Authorization` header | `Error: No Authorization header found. Cannot authenticate with Gateway.` |
| anything else | prefixed `Unable to generate recommendations: ` |

They are required as a contract and as the correlation keys in the logs — neither is passed to the
model or to a tool, because nothing in this catalogue is customer-specific. Requiring them anyway
keeps every sub-agent's payload the same shape and keeps a turn traceable to a customer and a
session in CloudWatch.

`query` is read first, `prompt` second. The second key is what the supervisor's earlier payloads
used; it is still accepted so an older supervisor talking to this runtime keeps working.

(Separately: the runtime's own `X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` header must be at least
33 characters, or the invocation is rejected with a 400 before the container sees it.)

### The tools the two gateways publish

**`sponsored-products-gw` → `SponsoredProductsLambda`** — 20 paid placements across five categories,
each carrying a sponsor company, a `sponsor_tier` (platinum / gold / silver / bronze) and a
`priority` where 1 wins.

| Tool | Arguments | Ordering |
| --- | --- | --- |
| `get_top_rated_sponsored` | `category`, `limit` | rating, then review count |
| `get_highest_priority_sponsored` | `category`, `limit` | priority (1 highest), then rating |
| `get_sponsored_by_tier` | `sponsor_tier` (required), `limit` | priority within the tier — any `category` is ignored |

**`organic-products-gw` → `OrganicProductsLambda`** — 25 catalogue rows across the same five
categories, carrying rating, review count, units sold, stock and a derived popularity score
(`rating × 0.3 + ln(reviews+1) × 0.3 + ln(units_sold+1) × 0.4`).

| Tool | Arguments | Ordering |
| --- | --- | --- |
| `get_top_rated_organic` | `category`, `limit`, `include_out_of_stock` | rating, then review count |
| `get_best_sellers` | `category`, `limit`, `include_out_of_stock` | units sold, then rating |
| `get_most_popular` | `category`, `limit`, `include_out_of_stock` | popularity score |

Categories are `smartphone`, `laptop`, `smartwatch`, `speaker`, `headphones`. `limit` defaults to 10
and is capped at 50. Out-of-stock rows are excluded unless asked for.

Tool names reach the model as the gateways publish them, except that hyphens become underscores
(`organic-products___get_most_popular` is shown as `organic_products___get_most_popular`): Amazon Nova
fails the request when it calls a tool with a hyphen in its name. The gateways are still called by the
original names. Spring AI's default generator would
prefix them with the MCP client's name — and since both sessions share one client name, both
gateways' tools would then answer to the same prefix despite publishing different tools.

### How the supervisor consumes it

`ProductRecommendationTool` exposes one `@Tool` method, `findProductRecommendations(query)`. It
resolves this runtime's id from the SSM parameter the stack writes
(`PRODUCT_RECOMMENDATION_AGENT_RUNTIME_ID_PARAM`), derives `customer_id` from the caller's token,
appends `-product` to the session id, and hands the answer straight back to its own model.

## The recommendation strategy

The system prompt is the same for every request — there is nothing customer-specific in it. It asks for three organic and two sponsored products by default, sponsored placements mixed
in naturally and **labelled as sponsored**, out-of-stock rows excluded unless requested, and a
summary of the tools used at the end. Explicit quantities in the question override the default.

## Configuration

Everything is environment-overridable; the CDK stack sets the deployed values.

| Setting | Default | Notes                                                                                                                                                                          |
| --- | --- |--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `SPONSORED_GATEWAY_ID` | unset | Set by `ProductRecommendationAgentStack` from the sponsored gateway custom resource.                                                                                           |
| `ORGANIC_GATEWAY_ID` | unset | Set the same way from the organic gateway.                                                                                                                                     |
| `gateway.request-timeout` | `60s` | Covers a Lambda cold start behind the gateway, not just the call.                                                                                                              |
| `gateway.connect-timeout` | `10s` | TCP/TLS only.                                                                                                                                                                  |
| `BEDROCK_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model id or inference profile this agent invokes. Set by the stack from `BEDROCK_AGENT_MODEL_ID` at deploy time (see `cdk/README.md`).                                     |
| `BEDROCK_PROMPT_ID` / `_VERSION` | unset / `DRAFT` | **Fatal when unset.** Set by `ProductRecommendationAgentStack`; the wording is not in this image. |
| `BEDROCK_GUARDRAIL_ID` / `_VERSION` | unset / `DRAFT` | With no id the advisor is not registered at all and the agent warns loudly that model calls run unguarded.                                                                     |
| `AWS_REGION` | `eu-west-1` | Used for both gateway hosts, the guardrail and the model.                                                                                                                      |
| `spring.ai.mcp.client.enabled` | `false` | Deliberate. The starter is on the classpath for the MCP SDK and the tool callbacks, not its wiring — there is nothing to connect at startup when every session is per request. |
| `server.max-http-request-header-size` | `16KB` | See below.                                                                                                                                                                     |
| `LOG_LEVEL` | `INFO` |                                                                                                                                                                                |

**Either** gateway id missing is fatal to every request: the agent logs
`SPONSORED_GATEWAY_ID and ORGANIC_GATEWAY_ID environment variables not set` (naming only the ones
actually absent) at startup, and each invocation then answers with that same message rather than
dialling a nonsense host.

## Building and running

```bash
mvn test                                                # unit + context tests, no AWS calls
mvn spring-boot:run                                     # needs AWS credentials, a real BEDROCK_PROMPT_ID and two real gateway ids
docker build -t product-recommendation-agent .          # JVM image
docker build -f Dockerfile.native -t product-recommendation-agent-native .   # GraalVM native image
```

Deployed by `ProductRecommendationAgentStack` as part of the usual `./scripts/deploy-infrastructure.sh`. Checked
end to end against the deployed runtime with:

```bash
./scripts/check-subagents.sh --verify-product-recommendation
```

That check signs the test customer in, invokes the runtime for real with *"Can you recommend some
products for me?"* and reads its CloudWatch logs back to confirm it reached the gateway tools, so
budget a model round trip plus ten to twenty seconds of log propagation.

## Tests worth knowing about

- **`ProductRecommendationAgentControllerTest`** — the three refusals (no customer, no session, no
  token), the `prompt`/`query` fallback, that the model is asked for a blend with *both* gateways'
  tools attached, that **both** clients are closed when the call is done, that a gateway failure is
  *reported* rather than thrown, and that the invocation counter only counts authenticated turns.
- **`GatewayToolProviderTest`** — `followsTheCursorUntilTheGatewayRunsOutOfTools` is the one that
  matters. Spring AI's `SyncMcpToolCallbackProvider` calls `listTools()` once and ignores
  `nextCursor`, which would silently drop tools the moment a gateway grows past one page. Also
  covers hiding hyphens in tool names from the model while calling each gateway by its own,
  refusing to open when *either* id is missing, and normalising a bearer token that arrives with or
  without the `Bearer` scheme.
- **`GatewaySessionTest`** — `closesTheRemainingClientsWhenOneFails`. With two clients per session, a
  client that throws on close would otherwise leave the one behind it open for the rest of the
  container's life.
- **`GuardrailWiringTest`** — the advisor appears when an id is set and stands down cleanly when it
  is not, and the version defaults to `DRAFT` locally while a deployed runtime gets the pinned
  numeric version.
- **`GatewayPropertiesTest`** — both hosts are built from the ids and region *without* the `/mcp`
  path, because `HttpClientStreamableHttpTransport` appends its own.

## Things that will bite you

**There is no `jwt_token` fallback here.** Unlike the personalization agent, this agent reads the
token from the `Authorization` header only. `requestHeaderAllowlist: ["Authorization"]` on the
runtime is what lets it through, and a redeploy that drops the allowlist makes *every* request
answer `No Authorization header found` — which reads like an auth bug in the supervisor rather than
a runtime configuration gap.

**Tomcat's 8 KB header default.** AgentCore forwards 9–10 KB of headers on `/invocations` — its own
routing and trace headers plus the allowlisted bearer token. Tomcat answers 400 from *below* the
servlet layer, so no handler here ever sees the request, while `/ping` carries no token, stays under
8 KB and keeps returning 200. The agent reports healthy and every invocation fails. Hence 16 KB, and
hence `Http11Processor` pinned at INFO in `application.yaml` — it is the only logger that names the
cause. The cost is one stack trace for the data plane's opening TLS `ClientHello`, which this
container serves plaintext on 8080 by contract; Tomcat demotes repeats to DEBUG.

**Sessions must not be shared.** `GatewaySession` is a `record` carrying both MCP clients and their
tool callbacks precisely because the callbacks hold a reference to the client they came from — the
session has to outlive the model call that uses them, and close with it. Hoisting the clients to a
singleton to save two handshakes would give every concurrent caller the first caller's authority.

**Half a session is worse than none.** `open()` connects both gateways or neither. A session holding
only the sponsored tools would still produce a fluent, confident answer — made entirely of paid
placements, with nothing in the output saying the organic half was missing.

**OTLP metrics do not follow the traces endpoint.** The metrics registry defaults to a hardcoded
`localhost:4318/v1/metrics` that nothing listens on; left alone it logged a 23-line stack trace
13–14 times a minute — enough to evict real lines from any log check that reads a bounded number of
events. `application.yaml` points it where the spans already go.

**Native images need four hints.** `AgentCoreRuntimeHints` registers what Spring's AOT engine cannot
infer: the `@AgentCoreInvocation` dispatch target (without it every `POST /invocations` returns 500
while `/ping` stays green), the CGLIB proxy for the starter's method registry, two Caffeine cache
classes chosen by name at runtime, and the AWS SDK execution interceptor the AgentCore memory module
contributes through a classpath resource — registered here too, so adding memory to this agent later
does not quietly reopen the failure. Each was found by building the image and watching where it
failed. None of it affects the JVM build.
