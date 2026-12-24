# Agents

Six Spring Boot applications, each deployed as its own **AgentCore Runtime**. One of them talks to
the customer; the other five are specialists it calls as tools.

There is no orchestration code in this directory. The supervisor attaches the five specialists to a
Bedrock Converse call as `@Tool` methods and the *model* decides which one to reach for — so
"collaboration" here means a tool call that happens to cross a runtime boundary, carrying the
customer's own bearer token with it. Each specialist runs in its own container, under its own CDK
stack, with its own gateway, its own data and its own log group.

| Agent | Supervisor's tool | Answers | Gets its data from |
| --- | --- | --- | --- |
| [**supervisor-agent**](supervisor-agent/README.md) | — (it *is* the caller) | everything, by delegating | the five below |
| [**order-management-agent**](order-management-agent/README.md) | `findOrderDetails` | order tracking, returns, inventory | one gateway → 2 Lambdas, 4 MCP tools |
| [**personalization-agent**](personalization-agent/README.md) | `findCustomerPreferences` | demographics, preferences, browsing behaviour | one gateway → 2 Lambdas, 3 MCP tools (one reads a Knowledge Base) |
| [**product-recommendation-agent**](product-recommendation-agent/README.md) | `findProductRecommendations` | product picks, blending paid and organic | **two** gateways → 2 Lambdas, 6 MCP tools |
| [**troubleshooting-agent**](troubleshooting-agent/README.md) | `findTroubleshootingGuidance` | product problems, FAQs, warranty | one gateway → 1 Lambda → a Knowledge Base |
| [**browser-agent**](browser-agent/README.md) | `captureWebPage` | what a web page looks like | an AgentCore Browser session — no gateway at all |

Each agent's README is the authoritative account of that agent: its capability table, its IAM, its
invocation contract, and the things that will bite you. This page is only about how the six fit
together.

## How they fit together

```mermaid
flowchart LR
    CUST["Customer<br/>frontend or test client"]

    subgraph SUPBOX["Supervisor runtime"]
        SUP["SupervisorAgent<br/>five @Tool methods"]
    end

    CUST -->|"POST /invocations · Bearer JWT<br/>text/event-stream back"| SUP

    SUP -->|"ConverseStream"| MODEL["Amazon Nova Pro"]
    SUP <-->|"facts · preferences · summaries"| LTM["AgentCore Memory<br/>short + long term"]
    SUP -->|"GetPrompt at startup"| PM["Bedrock Prompt Management"]

    SUP -->|"InvokeAgentRuntime<br/>same JWT · session id + suffix"| ORD["order-management"]
    SUP --> PERS["personalization"]
    SUP --> PROD["product-recommendation"]
    SUP --> TS["troubleshooting"]
    SUP --> BROW["browser"]

    ORD -->|"MCP · customer's token"| GW1["order-management-gateway<br/>+ Cedar policy engine"]
    PERS -->|"MCP · customer's token"| GW2["personalization-gateway"]
    PROD -->|"MCP · customer's token"| GW3["sponsored-products-gw<br/>organic-products-gw"]
    TS -->|"MCP · customer's token"| GW4["troubleshooting-gateway"]
    BROW -->|"signed CDP"| BR["AgentCore Browser<br/>aws.browser.v1"]
    ORD & PERS & PROD & TS & BROW -->|"GetPrompt at startup"| PM

    GW1 --> L1["Orders · Inventory λ"]
    GW2 --> L2["Customer DB · Browsing KB λ"]
    GW3 --> L3["Sponsored · Organic λ"]
    GW4 --> L4["KB query λ"]

    L2 --> KB["Bedrock Knowledge Bases<br/>Titan Embed v2 · S3 Vectors"]
    L4 --> KB
```

## One question, all the way down

```mermaid
sequenceDiagram
    autonumber
    participant C as Customer
    participant S as Supervisor
    participant M as AgentCore Memory
    participant BR as Amazon Bedrock
    participant A as A specialist runtime
    participant G as Its gateway

    C->>S: POST /invocations · Bearer JWT · session id (≥33 chars)
    S->>S: GetUser → custom:customer_id; conversation id = customerId:sessionId
    S->>M: replay 20 messages + retrieve facts, preferences, summaries
    S->>BR: ConverseStream · five tools attached
    BR-->>S: "call findOrderDetails(…)"
    S->>A: POST /runtimes/{arn}/invocations · the same JWT · sessionId + "-order"
    A->>G: initialize MCP as the customer, listTools
    G-->>A: the tools it publishes right now
    A->>BR: Converse with those tools attached
    A-->>S: { response } — prose, never an exception
    S->>BR: the tool result goes back to the model
    BR-->>S: answer deltas
    S-->>C: messageStart → contentBlockDelta… → messageStop
    S->>M: the turn is written back as memory events
```

Two things are worth pulling out of that.

**The token travels the whole way.** The customer's Cognito JWT authenticates the supervisor's
runtime, is forwarded verbatim to the specialist's runtime, and is relayed again into the MCP
session the specialist opens against its gateway. Every hop authorizes as *the customer*, not as an
execution role — which is why the order-management gateway can enforce a Cedar policy on the
arguments the model passed, and why no agent may hold a long-lived gateway client.

**Adding a specialist is more than writing a class.** Every `SubAgentTool` bean is registered on the
supervisor's `ChatClient` automatically, but the model only reaches for tools the system prompt
names — and that prompt lives in Bedrock Prompt Management, built by the `SupervisorSystemPrompt`
construct in the CDK app. A new tool that is not added there compiles, deploys, and is never called.

## What they share, and where they diverge

Everything in this directory is the same Spring Boot 4.1 / Spring AI application shape: a bean method
annotated `@AgentCoreInvocation`, discovered by `spring-ai-agentcore-runtime-starter`, which owns
`POST /invocations` and `/ping` on 8080. All six screen input and output through the same Bedrock
Guardrail — called out of band by a `GuardrailAdvisor`, because Spring AI's Converse model has no
guardrail plumbing of its own — and all six **fail closed** when the guardrail is unreachable. All
six export `gen_ai.*` spans over OTLP to CloudWatch GenAI Observability at sampling 1.0. All six
build to an ARM64 container, with a `Dockerfile.native` alongside for GraalVM.

The differences are the interesting part:

| | supervisor | order-mgmt | personalization | product-rec | troubleshooting | browser |
| --- | --- | --- | --- | --- | --- | --- |
| **Model** | Nova Pro | Nova Pro | Nova Pro | Nova Pro | Nova Pro | Nova Pro |
| **System prompt** | Bedrock Prompt Management (fatal if missing) | same | same | same | same | same |
| **Tools** | five sub-agents, compiled in | discovered from the gateway per call | discovered per call | discovered per call, two gateways | discovered per call | compiled in (browse, screenshot) |
| **Memory** | short **and** long term | none | short term | none — stateless | short term | none |
| **Knowledge Base** | no | no | yes, via a Lambda | no | yes, via a Lambda | no |
| **Response** | `text/event-stream` (Converse frames) | `{ response }` | `{ response }` | `{ response }` | `{ response }` | `{ response, screenshots[] }` |
| **Names the customer to the model** | yes | yes | yes, twice | **no**, deliberately | yes, twice | n/a |

A few of those choices carry more weight than the table suggests:

- **Only the supervisor reads long-term memory.** The specialists contribute events; the facts,
  preferences and summaries AgentCore extracts from them are retrieved by the supervisor alone,
  under the actor key `customerId` — never the session, or every conversation would get its own
  namespace and recall nothing.
- **Session ids are namespaced per specialist.** The supervisor appends `-order`,
  `-personalization`, `-product`, `-troubleshoot` or `-browser` to its own session id before
  invoking, so the two agents that keep history keep it apart from each other's.
- **Specialists return failures, they do not throw them.** The caller is a model deciding what to
  say next; a sentence it can read beats a stack trace it cannot.
- **The screenshot never enters a model context.** The browser agent files the PNG in an artifact
  store and answers with prose plus the bytes; the supervisor's `BrowserTool` splits them again,
  handing the model the prose and the stream the image as a non-standard `screenshot` frame.

## Building, running, checking

Built from the repository root — this directory has no aggregator POM of its own; the six modules
are listed in the root `pom.xml`.

```bash
mvn -q test                          # every agent's unit and context tests, no AWS calls
mvn -q -pl agents/browser-agent test # just one
```

Any single agent can be run on its own against a deployed stack:

```bash
cd agents/supervisor-agent && mvn spring-boot:run
```

Deployment is the whole system at once, from the root:

```bash
./scripts/deploy-infrastructure.sh
```

and the deployed agents are exercised for real — a model round trip apiece — with:

```bash
./scripts/check-subagents.sh                       # all five specialists, one at a time
./scripts/check-subagents.sh --verify-browser      # just the one
./scripts/check-supervisor.sh                      # does the supervisor answer a real customer?
./scripts/check-supervisor-delegation.sh           # which specialist did it actually hand to?
./scripts/show-agent-logs.sh supervisor            # CloudWatch, last 30 minutes
```

`check-supervisor.sh` only proves an answer came back; `check-supervisor-delegation.sh` is the one
that reads CloudWatch to establish *which* specialist the question reached. A delegation check
whose query falls outside a specialist's advertised scope will fail correctly — the supervisor
refuses to delegate, and that is the right answer.

## Things that will bite you across all six

Each README carries the traps specific to its agent. These are the ones that are not:

**`Authorization` must be on the runtime's `requestHeaderAllowlist`.** The AgentCore Runtime strips
the header otherwise, and nothing in the container ever sees the customer's token — so every
delegation and every gateway session fails to authenticate, while `/ping` keeps answering 200. It
is set in CDK; a redeploy that drops it fails silently.

**Session ids must be at least 33 characters.** The runtime rejects a shorter
`X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` with a 400 before the container is reached, so the
failure looks like the agent rather than the caller.

**Tomcat's 8 KB header default is too small.** AgentCore forwards 9–10 KB of headers on
`/invocations` — routing, trace and the allowlisted bearer token, which grows with the caller's
Cognito groups. Tomcat answers 400 from below the servlet layer, so no handler sees the request and
no log line explains it, while token-free `/ping` stays under the limit and reports healthy.

**A specialist has to be reachable *and* named.** Runtime ids reach the supervisor through
Parameter Store (`*_AGENT_RUNTIME_ID_PARAM`); a blank one makes that tool report a missing
environment variable to the model rather than throwing, which reads as the model choosing not to
delegate.
