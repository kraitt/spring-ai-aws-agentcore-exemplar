# Supervisor Agent

The agent the customer actually talks to. It resolves who is asking, decides which of the five
specialists can answer, calls them as tools, and streams the answer back as it is written.

Everything that makes it a supervisor rather than an ordinary Spring AI agent is in the wiring
rather than in the orchestration code: the sub-agents are `@Tool` methods, the conversation is
AgentCore Memory, the instructions live in Bedrock Prompt Management, and the model is Amazon
Nova Pro. There is no routing logic in this repository — the model picks the tool.

```mermaid
flowchart LR
    CLIENT["Frontend / test client<br/>Bearer JWT"]

    subgraph RUNTIME["AgentCore Runtime · this container"]
        direction TB
        INV["SupervisorInvocations<br/>@AgentCoreInvocation"]
        ENC["ConverseEventStream<br/>text deltas → Converse frames"]
        AGENT["SupervisorAgent<br/>Spring AI ChatClient"]
        GUARD["GuardrailAdvisor"]
        MEM["MessageChatMemoryAdvisor<br/>+ one advisor per memory strategy"]
        TOOLS["findCustomerPreferences · findOrderDetails<br/>findProductRecommendations<br/>findTroubleshootingGuidance · captureWebPage"]
        RELAY[("ScreenshotRelay<br/>keyed by session id")]
        INV --> AGENT --> GUARD --> MEM --> TOOLS
        AGENT -->|"deltas"| ENC
        TOOLS -->|"PNG, out of band"| RELAY
        RELAY -->|"drained after the text"| ENC
        ENC --> INV
    end

    CLIENT -->|"POST /invocations"| INV
    INV -->|"text/event-stream"| CLIENT

    AGENT -->|"ConverseStream"| MODEL["Amazon Nova Pro"]
    GUARD -->|"ApplyGuardrail<br/>input and output"| GR["Bedrock Guardrail"]
    AGENT -->|"GetPrompt, once at startup"| PROMPT["Bedrock Prompt Management"]
    MEM <-->|"events + retrieval"| ACM["AgentCore Memory<br/>facts · preferences · summaries"]
    INV -.->|"GetUser"| COG["Cognito user pool"]
    TOOLS -->|"InvokeAgentRuntime<br/>Bearer JWT forwarded"| SUB["Five sub-agent runtimes"]
    RUNTIME -.->|"OTLP"| OTEL["CloudWatch<br/>GenAI Observability"]
```

## One turn, end to end

```mermaid
sequenceDiagram
    autonumber
    participant U as Client
    participant RT as AgentCore Runtime
    participant S as SupervisorAgent
    participant CG as Cognito
    participant M as AgentCore Memory
    participant BR as Amazon Bedrock
    participant T as Sub-agent tool
    participant SA as Sub-agent runtime

    U->>RT: POST /invocations · Bearer JWT · session id
    RT->>RT: validate JWT against the Cognito pool
    RT->>S: { prompt } + allowlisted Authorization header
    S->>CG: GetUser(access token)
    CG-->>S: custom:customer_id, given_name, family_name
    Note over S: conversation id = customerId:sessionId —<br/>the actor every memory record is filed under
    S->>S: render the prompt template with the customer's name
    S->>BR: ApplyGuardrail (INPUT)
    BR-->>S: none / GUARDRAIL_INTERVENED
    S->>M: replay the last 20 messages + retrieve facts, preferences, summaries
    S->>BR: ConverseStream, five tools attached
    BR-->>T: findOrderDetails(query)
    T->>T: GetParameter → runtime id, GetCallerIdentity → account
    T->>SA: POST /runtimes/{arn}/invocations · same JWT · session id + -order
    SA-->>T: the specialist's answer
    T-->>BR: handed to the model as the tool result
    BR-->>S: answer deltas
    S->>BR: ApplyGuardrail (OUTPUT), a segment at a time
    S-->>U: messageStart → contentBlockDelta… → contentBlockStop → screenshot? → messageStop
    S->>M: the turn is written back as memory events
```

The delegation is the model's choice, not the code's. Every `SubAgentTool` bean is registered on
the `ChatClient` automatically, so adding a specialist is a matter of writing one class — but the
model only reaches for tools the system prompt names, and that prompt is a deployed resource. A new
tool has to be added to the `SupervisorSystemPrompt` construct in the CDK app as well, or it will
sit there unused.

## Bedrock and AgentCore capabilities in use

| Capability | Where it appears | What it is doing here                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| --- | --- |----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **AgentCore Runtime** | `CustomerSupportAssistantStack`, `spring-ai-agentcore-runtime-starter` | Serverless ARM64 container with per-session isolation. The starter owns `POST /invocations` and `/ping` on 8080; this agent contributes one bean method annotated `@AgentCoreInvocation` and returns a `Flux`, which Spring MVC streams rather than serialises.                                                                                                                                                                                                                                                                                                            |
| **AgentCore Runtime (outbound)** | `SubAgentToolSupport.invokeRuntime` | The supervisor is also a *client* of the runtime data plane: each tool POSTs to `bedrock-agentcore.{region}.amazonaws.com/runtimes/{arn}/invocations?qualifier=DEFAULT`. Not a SigV4 SDK call — the sub-agents sit behind JWT authorizers, so the customer's own bearer token is forwarded and the specialist acts as the customer, not as the supervisor.                                                                                                                                                                                                                 |
| **AgentCore Identity** | `customJwtAuthorizer` + `requestHeaderAllowlist` on the runtime | Inbound: the runtime validates the Cognito JWT before the container sees the request. Outbound: `requestHeaderAllowlist: [Authorization]` is the only reason the token survives into the container — without it the sub-agent tools have nothing to forward and every delegation fails to authenticate.                                                                                                                                                                                                                                                                    |
| **AgentCore Memory — short term** | `AgentCoreShortTermMemoryRepository`, `MessageWindowChatMemory` | The last 20 messages of the conversation, replayed on each turn and written back after it. Filed under `customerId:sessionId`.                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| **AgentCore Memory — long term** | `MEMORY_LONG_TERM_AUTO_DISCOVERY=true`, `AgentCoreMemory` | What AgentCore extracted from *earlier* sessions: `FactExtractor` → `/facts/{actorId}`, `PreferenceLearner` → `/preferences/{actorId}`, `SessionSummarizer` → `/summaries/{actorId}/{sessionId}`. Discovered by calling `GetMemory` once at startup and building one retrieval advisor per strategy, so the ids and namespaces stay the memory resource's to define. Only the supervisor reads these; the sub-agents contribute events and rely on it for cross-session context.                                                                                           |
| **AgentCore Browser** | indirect, via `BrowserTool` → browser sub-agent | The supervisor never opens a browser itself. It splits the sub-agent's answer: prose to the model, PNG to the `ScreenshotRelay`, which the stream drains into `screenshot` frames after the text. See [`agents/browser-agent/README.md`](../browser-agent/README.md).                                                                                                                                                                                                                                                                                                      |
| **AgentCore Gateway** | indirect, via the four MCP-backed sub-agents | The supervisor holds no gateway and speaks no MCP. Each specialist owns its own Gateway and validates the forwarded JWT there.                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| **AgentCore Observability** | `AGENT_OBSERVABILITY_ENABLED`, `UNIFIED_TRACES_DESTINATION_ENABLED`, `management.*` | Spring AI's Micrometer observations (`gen_ai.*` spans, token usage, tool spans) bridged onto OpenTelemetry and exported over OTLP to the collector the runtime provides. Sampling is 1.0 — a sampled-out turn loses the whole span tree for that conversation. Spans go to this agent's own log group rather than the shared `aws/spans` one. `custom.agent.invocations` counts streams that were subscribed to, not ones that were merely built.                                                                                                                          |
| **Bedrock Converse / ConverseStream** | `spring-ai-starter-model-bedrock-converse` | The model call, with the five sub-agent tools attached. Streamed: `ChatClient.stream().content()` produces text deltas, and `ConverseEventStream` reframes them as the Converse events the client already reads.                                                                                                                                                                                                                                                                                                                                                           |
| **Bedrock Prompt Management** | `BedrockSystemPromptTemplate`, `SupervisorSystemPrompt` | The agent's instructions are not in this image. `GetPrompt` is called once at startup against a pinned version, and the `{{customer}}` placeholder is substituted here — Bedrock only expands variables for callers that invoke a prompt by ARN, and this agent makes its own Converse call. Unlike the guardrail, a missing prompt is **fatal**: the agent refuses to start rather than answer customers with no instructions.                                                                                                                                            |
| **Bedrock Guardrails** | `GuardrailAdvisor`, `CustomerSupportGuardrail` | `ApplyGuardrail` called out of band — Spring AI's Converse model has no guardrail plumbing of its own. Ordered outermost so it screens the customer's own words rather than a prompt chat memory has already rewritten. Fails **closed**: an unreachable guardrail aborts the turn.                                                                                                                                                                                                                                                                                        |
| **Amazon Cognito** | `CognitoUserService` | `GetUser` on the access token, for `custom:customer_id` and the customer's name. Authorizes on the token in the request body rather than on SigV4, so the client carries *anonymous* credentials and the execution role needs no `cognito-idp` permission at all.                                                                                                                                                                                                                                                                                                          |

Configured but inert: the `spring.ai.agentcore.evaluations` block in `application.yaml`.
`spring-ai-agentcore-evaluations` is not on the classpath — neither the runtime starter nor the
memory module pulls it — so nothing reads those properties today. Adding the dependency is what
would turn them on.

### IAM the supervisor needs

All on the shared execution role in `CustomerSupportAssistantStack`:

| Policy | Actions | Scoped to |
| --- | --- | --- |
| `BedrockAccess` | `InvokeModel`, `InvokeModelWithResponseStream` | foundation models and this account's inference profiles |
| `GuardrailAccess` | `bedrock:ApplyGuardrail` | the guardrail's ARN |
| `PromptManagementAccess` | `bedrock:GetPrompt` | the prompt ARN **and** `…:*` — a pinned read authorizes against the version-qualified ARN |
| `AgentCoreMemoryAccess` | `CreateEvent`, `ListEvents`, `RetrieveMemoryRecords`, …, and `GetMemory` | the memory resource. `GetMemory` is the one read at startup rather than per turn; without it the agent fails to start rather than quietly losing recall |
| `AgentCoreWorkloadIdentityAccess` | `bedrock-agentcore:InvokeAgentRuntime` | `agent-runtime/cust_support_*` only |
| (inline) | `ssm:GetParameter`, `sts:GetCallerIdentity` | the `*_AGENT_RUNTIME_ID_PARAM` parameters; the account behind the ARNs is only known at run time |

## The invocation contract

```jsonc
// request
{ "prompt": "where is my order 12345?" }
```

The response is `text/event-stream`, carrying Bedrock Converse event frames — Spring writes the
`data:` prefix, so nothing in `ConverseEventStream` deals in SSE syntax:

```jsonc
{"event":{"messageStart":{"role":"assistant"}}}
{"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":"Your order "}}}}
{"event":{"contentBlockStop":{"contentBlockIndex":0}}}
{"event":{"screenshot":{"url":"https://…","width":1456,"height":819,"dataUrl":"data:image/png;base64,…"}}}
{"event":{"messageStop":{"stopReason":"end_turn"}}}
```

A request carrying no prompt fails as an **error status**, before the 200 and the first frame have
gone out — the agent is called from `invoke` rather than from inside the returned stream precisely
so that stays possible. Once the stream has opened, the only way left to report a failure is an
error frame: a mid-stream failure emits `contentBlockStop` (so the partial answer the consumer has
accumulated is flushed rather than discarded) followed by `{"error":…,"error_type":…}`, and
**omits `messageStop`** — that omission is what marks the answer incomplete.

`screenshot` is not a Converse event; it is this repository's own, and both consumers skip event
names they do not know, so it costs nothing to a client that has not learned it.

## Configuration

Everything is environment-overridable; the CDK stack sets the deployed values.

| Setting | Default | Notes |
| --- | --- | --- |
| `BEDROCK_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model id or inference profile this agent invokes. Set by the stack from `BEDROCK_SUPERVISOR_MODEL_ID` at deploy time (see `cdk/README.md`). |
| `BEDROCK_PROMPT_ID` / `_VERSION` | unset | **Fatal when unset.** The wording is not in this image. |
| `BEDROCK_GUARDRAIL_ID` / `_VERSION` | unset | With no id the advisor is not registered at all and the agent warns at startup that model calls run unguarded. |
| `MEMORY_ID` | unset | Short-term memory. |
| `MEMORY_LONG_TERM_AUTO_DISCOVERY` | `false` | On only for the supervisor. Off by default because startup would otherwise reach the control plane on every local container run. |
| `*_AGENT_RUNTIME_ID_PARAM` | unset | Parameter Store names, one per sub-agent. A blank one makes that tool report a missing environment variable to the model rather than throwing. |
| `AWS_REGION` | `eu-west-1` | Region for the sub-agent runtimes, the user pool, SSM and STS. |
| `server.max-http-request-header-size` | `16KB` | See below. |
| `spring.ai.bedrock.converse.chat.options` | `max-tokens 8192` | |

## Building and running

```bash
mvn test                                   # unit + context tests, no AWS calls
mvn spring-boot:run                        # needs AWS credentials and a deployed stack to point at
docker build -t supervisor-agent .         # JVM image
docker build -f Dockerfile.native -t supervisor-agent-native .   # GraalVM native image
```

Deployed by `CustomerSupportAssistantStack` as part of the usual `./scripts/deploy-infrastructure.sh`. Checked
against the deployed runtime with:

```bash
./scripts/check-supervisor.sh                                  # does it answer a real customer?
./scripts/check-supervisor-delegation.sh                       # every delegation, one at a time
./scripts/check-supervisor-delegation.sh --verify-supervisor-basic   # fastest "is it alive"
```

`check-supervisor.sh` streams the answer back and names no sub-agent;
`check-supervisor-delegation.sh` is the one that reads CloudWatch to establish *which* specialist
the question was handed to. Each check is a real invocation, so budget a model round trip apiece.

## Tests worth knowing about

- **`SupervisorInvocationsWiringTest`** — the two failures only a built context shows: the
  `@AgentCoreInvocation` method not being found by the starter's scanner (the app still starts,
  `/ping` still answers, every invocation fails with "No @AgentCoreInvocation method found"), and
  the frame encoder being handed the wrong `ObjectMapper`.
- **`SupervisorInvocationsTest`** — drives the *starter's* controller through MockMvc. The starter
  declares `Object` as its return type, so nothing in this codebase would fail if a `Flux` handed
  back through it stopped being streamed and started being serialised.
- **`ModelSelectionWiringTest`** — the seam between the CDK environment variable and the model
  actually invoked, which lives in `application.yaml` rather than in Java.
- **`LongTermMemoryWiringTest`** — that the retrieval advisors appear when the runtime asks for them
  and that only the long-term half is taken (the memory bean also carries a short-term advisor on a
  different message window; attaching both replays the conversation twice).
- **`GuardrailAdvisorTest`** — input and output screening, and that a guardrail failure fails closed.

## Things that will bite you

**Tomcat's 8 KB header default.** AgentCore forwards 9–10 KB of headers on `/invocations` — its own
routing and trace headers plus the allowlisted bearer token, which grows with the caller's Cognito
groups and scopes. Tomcat answers 400 from *below* the servlet layer, so no handler here ever sees
the request, while `/ping` carries no token, stays under 8 KB and keeps returning 200. The agent
reports healthy and every invocation fails. Hence 16 KB, and hence `Http11Processor` pinned at INFO
— it is the only logger that names the cause.

**Session ids must be at least 33 characters.** The runtime rejects a shorter
`X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` with a 400 before the container sees it.

**The actor has to be the customer, not the session.** `conversationId` is `customerId:sessionId`,
and the memory module splits it on the first colon. An actor that changed per session would give
every conversation its own `/facts/{actorId}` namespace and leave nothing to recall from the last
one — long-term memory would still be written and never usefully read.

**Guardrail streaming is segment-granular.** The blocking path screens the whole answer; the
streaming path screens a sentence (or 400 characters) at a time and releases each segment once it
has passed, so the customer starts reading after the first sentence rather than the last. The
narrowing is real: a segment already delivered cannot be taken back, so a refusal on a later
segment replaces the *rest* of the answer, and a policy that can only recognise a violation from
the whole answer will not catch it here.

**Native images need two hints the AOT engine cannot infer.** `MessageChatMemoryAdvisor`'s default
scheduler lives in a static field on `BaseAdvisor` that a native image leaves null — every request
fails with "scheduler cannot be null" while the agent still reports healthy — so the scheduler is
named explicitly. And `@ConditionalOnProperty` is evaluated at *build* time under AOT, so a native
build with `MEMORY_LONG_TERM_AUTO_DISCOVERY` unset prunes the retrieval advisors permanently;
setting the variable on the runtime afterwards will not bring them back. Both work on the JVM image
the stack builds by default.

**OTLP metrics do not follow the traces endpoint.** The metrics registry defaults to a hardcoded
`localhost:4318/v1/metrics` that nothing listens on; left alone it logged a 23-line stack trace
13–14 times a minute — 86% of everything this runtime wrote to CloudWatch, enough to evict real
lines from any log check that reads a bounded number of events. `application.yaml` points it where
the spans already go.

**A caller insisting on `Accept: application/json` gets an empty 200.** The starter maps
`/invocations` for JSON alongside `text/event-stream`, so there is no 406 to tell them why. Every
invoker in this repository asks for `text/event-stream`, and a caller that asks for nothing in
particular is served the stream too.
