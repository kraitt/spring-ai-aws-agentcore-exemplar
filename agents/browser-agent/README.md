# Browser Agent

Opens a web address in an **AgentCore Browser** session, captures a screenshot of it, and
answers with the picture inline as a data URL.

It is the odd one out among the agents here. Every sibling gets its tools from Lambdas behind an
AgentCore Gateway; this one gets them from an AWS-managed browser, so there is no Gateway, no MCP
client, no gateway session and no tool schema to publish. It also holds no memory — a request
carries the address to visit, so there is no earlier turn worth surviving the invocation.

```mermaid
flowchart LR
    SUP["Supervisor agent<br/>captureWebPage tool"]

    subgraph RUNTIME["AgentCore Runtime · this container"]
        direction TB
        CTRL["BrowserAgentController<br/>@AgentCoreInvocation"]
        GUARD["GuardrailAdvisor"]
        CHAT["Spring AI ChatClient"]
        TOOLS["browseUrl · takeScreenshot<br/>spring-ai-agentcore-browser"]
        STORE[("ArtifactStore<br/>keyed by session id")]
        CTRL --> GUARD --> CHAT --> TOOLS
        TOOLS -->|"PNG"| STORE
        STORE -->|"drained on the way out"| CTRL
    end

    SUP -->|"POST /invocations<br/>Bearer JWT + session id"| CTRL
    CTRL -->|"response + screenshots[]"| SUP

    GUARD -->|"ApplyGuardrail<br/>input and output"| GR["Bedrock Guardrail"]
    CHAT -->|"Converse"| MODEL["Amazon Nova Pro"]
    TOOLS -->|"StartBrowserSession<br/>then signed CDP over Playwright"| BROWSER["AgentCore Browser<br/>aws.browser.v1"]
    BROWSER --> PAGE(["the page"])
    RUNTIME -.->|"OTLP"| OTEL["CloudWatch<br/>GenAI Observability"]
```

## One turn, end to end

```mermaid
sequenceDiagram
    autonumber
    participant SUP as Supervisor
    participant RT as AgentCore Runtime
    participant C as Controller
    participant BR as Amazon Bedrock
    participant T as Browser tool
    participant B as AgentCore Browser

    SUP->>RT: POST /invocations · Bearer JWT
    RT->>RT: validate JWT against the Cognito pool
    RT->>C: query + session_id
    C->>C: bind session_id to the tool-call context
    C->>BR: ApplyGuardrail (INPUT)
    BR-->>C: none / GUARDRAIL_INTERVENED
    C->>BR: Converse with the browser tools attached
    BR-->>T: takeScreenshot(url)
    T->>B: StartBrowserSession
    B-->>T: signed CDP WebSocket
    T->>B: navigate, screenshot (Playwright)
    T->>B: StopBrowserSession
    T-->>BR: a sentence describing what it captured
    Note over T: the PNG never enters the conversation —<br/>it is filed in the artifact store under session_id
    BR-->>C: the model's answer
    C->>BR: ApplyGuardrail (OUTPUT)
    C->>C: drain the store, budget 4 MB of image
    C-->>SUP: { response, screenshots[] } with data URLs
```

The image is kept out of the model's context deliberately. The tool tells the model *what* it
captured; the controller returns the bytes. A few hundred kilobytes of base64 per capture would
otherwise ride in the conversation for the rest of the turn, and again in the supervisor's.

## Bedrock and AgentCore capabilities in use

| Capability | Where it appears | What it is doing here |
| --- | --- | --- |
| **AgentCore Runtime** | `BrowserAgentStack`, `spring-ai-agentcore-runtime-starter` | Serverless ARM64 container with per-session isolation. Exposes `POST /invocations` and `/ping` on 8080; the invocation is an ordinary Spring bean method annotated `@AgentCoreInvocation`. |
| **AgentCore Browser (built-in)** | `agentcore.browser.*`, `spring-ai-agentcore-browser` | `aws.browser.v1`, an AWS-managed browser. The library starts a session, signs the CDP WebSocket it hands back, drives it with Playwright and stops the session again — all inside one tool call. |
| **AgentCore Identity** | `customJwtAuthorizer` on the runtime | Inbound only. The runtime validates the customer's Cognito JWT before the container sees the request; `requestHeaderAllowlist: [Authorization]` is what lets the token through at all. This agent authenticates *outbound* to nothing — the browser session is opened as the runtime's own execution role. |
| **AgentCore Observability** | `AGENT_OBSERVABILITY_ENABLED`, `management.*` in `application.yaml` | Spring AI's Micrometer observations (`gen_ai.*` spans, token usage) bridged onto OpenTelemetry and exported over OTLP to the collector the runtime provides. Sampling is 1.0. `custom.agent.invocations` counts turns this agent acted on. |
| **Bedrock Converse** | `spring-ai-starter-model-bedrock-converse` | `eu.amazon.nova-pro-v1:0` with tool calling. The model chooses the address and when to capture it; the system prompt telling it to is in Prompt Management. |
| **Bedrock Prompt Management** | `BedrockSystemPrompt`, `BrowserSystemPrompt` in the CDK app | The agent's instructions are not in this image. `GetPrompt` is called once at startup against a pinned version. It names no customer, so the text is sent as it is, and a prompt containing a `{{variable}}` is refused. A missing prompt is **fatal**: the agent refuses to start. |
| **Bedrock Guardrails** | `GuardrailAdvisor` | `ApplyGuardrail` called out of band — on the customer's prompt before the model sees it, and on the finished answer before the caller does. Spring AI's Converse model has no guardrail plumbing of its own. Fails **closed**: an unreachable guardrail aborts the turn rather than quietly running unguarded. |

Not used, on purpose: **AgentCore Gateway** (no Lambda tools to front), **AgentCore Memory** (no
conversation to carry) and **Knowledge Bases** (the page *is* the source).

### IAM the browser needs

Granted on the shared execution role in `CustomerSupportAssistantStack`, over two resources —
`arn:aws:bedrock-agentcore:{region}:aws:browser/aws.browser.v1` for the AWS-managed browser, and
`…:{account}:browser/*` for a custom one, should `AGENTCORE_BROWSER_IDENTIFIER` ever be pointed at
one:

```
bedrock-agentcore:StartBrowserSession          bedrock-agentcore:UpdateBrowserStream
bedrock-agentcore:StopBrowserSession           bedrock-agentcore:ConnectBrowserAutomationStream
bedrock-agentcore:GetBrowserSession            bedrock-agentcore:ConnectBrowserLiveViewStream
bedrock-agentcore:ListBrowserSessions
```

A bogus browser identifier reads as a missing IAM action rather than a missing resource, so check
what CloudTrail says the identifier was before widening any of this.

## The invocation contract

```jsonc
// request
{ "query": "Take a screenshot of https://aws.amazon.com/bedrock/agentcore/",
  "session_id": "the caller's conversation id" }

// response
{ "response": "PAGE: … SUMMARY: … TOOL SUMMARY: …",
  "screenshots": [ { "url": "https://…", "width": 1456, "height": 819,
                     "data_url": "data:image/png;base64,…" } ] }
```

Both fields are required; a blank one is answered with a message rather than an exception, because
the caller is a model deciding what to say next. `session_id` is not decoration — it is the key the
artifact store partitions on, and without it concurrent requests would drain each other's images.
(Separately, the runtime's own `X-Amzn-Bedrock-AgentCore-Runtime-Session-Id` header must be at
least 33 characters or the invocation is rejected with a 400 before the container sees it.)

Failures come back the same shape, prefixed `Unable to complete the browser request: `, with an
empty `screenshots`. Screenshots that would take the response over **4 MB** (measured before base64
expands them by a third) are dropped and *reported in the text*, because a response too large for
the runtime to carry fails with nothing in it at all.

### How the supervisor consumes it

`BrowserTool` in the supervisor is the only sub-agent tool that does not hand the model what the
sub-agent said. It splits the answer: prose to the model, images to the `ScreenshotRelay`, which
sends them to the console alongside the streamed answer.

## Configuration

Everything is environment-overridable; the CDK stack sets the deployed values.

| Setting | Default | Notes                                                                                                                                                                    |
| --- | --- |--------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `AGENTCORE_BROWSER_IDENTIFIER` | `aws.browser.v1` | Named in the stack rather than left to the library, so pointing at a custom browser (session recording, its own VPC) is a stack change, not a code change.               |
| `AGENTCORE_BROWSER_SESSION_TIMEOUT` | `120` | A ceiling for a page that will not settle, not an expected duration. The library's own default is 900s — a fifteen-minute lease, billed, on a lookup that takes seconds. |
| `agentcore.browser.viewport-width/height` | `1456` × `819` | The capture size, and the dimensions reported back with it.                                                                                                              |
| `agentcore.browser.screenshot-ttl-seconds` | `60` | Only ever covers a turn that failed between the tool returning and the response being built.                                                                             |
| `BEDROCK_MODEL_ID` | `eu.amazon.nova-pro-v1:0` | The model id or inference profile this agent invokes. Set by the stack from `BEDROCK_AGENT_MODEL_ID` at deploy time (see `cdk/README.md`).                                |
| `BEDROCK_PROMPT_ID` / `_VERSION` | unset / `DRAFT` | **Fatal when unset.** Set by `BrowserAgentStack`; the wording is not in this image. |
| `BEDROCK_GUARDRAIL_ID` / `_VERSION` | unset / `DRAFT` | With no id the advisor is not registered and the agent warns loudly at startup that model calls run unguarded.                                                           |
| `AWS_REGION` | `eu-west-1` | The browser client reads its region off the SDK client, so this has to be right for the session to start in the right place.                                             |
| `server.max-http-request-header-size` | `16KB` | See below.                                                                                                                                                               |

## Building and running

```bash
mvn test                                   # unit + context tests, no AWS calls
mvn spring-boot:run                        # needs AWS credentials and a real BEDROCK_PROMPT_ID; browses for real
docker build -t browser-agent .            # JVM image
docker build -f Dockerfile.native -t browser-agent-native .   # GraalVM native image
```

Deployed by `BrowserAgentStack` as part of the usual `./scripts/deploy-infrastructure.sh`. Checked end to end
against the deployed runtime with:

```bash
./scripts/check-subagents.sh --verify-browser
```

That check waits 20 seconds for CloudWatch, because a browser session has to be started and a page
loaded before anything is logged.

## Tests worth knowing about

- **`BrowserToolWiringTest`** — the controller is built entirely from beans *the library*
  contributes (`ToolCallbackProvider`, `ArtifactStore`). A renamed bean, a condition that stops
  matching, or a second candidate for either type leaves the agent failing to start while every
  unit test still passes. This one also catches the AWS SDK version pin: at 2.41.22 the browser
  client bean dies with `NoClassDefFoundError: BrowserEnterprisePolicy`.
- **`BrowserAgentControllerTest`** — the session-id plumbing, the 4 MB budget, and that a browser
  failure is reported rather than thrown.
- **`GuardrailWiringTest`** — the advisor appears when an id is set and stands down cleanly when it
  is not.

## Things that will bite you

**Tomcat's 8 KB header default.** AgentCore forwards 9–10 KB of headers on `/invocations` — its own
routing and trace headers plus the allowlisted bearer token. Tomcat answers 400 from *below* the
servlet layer, so no handler here ever sees the request, while `/ping` carries no token, stays under
8 KB and keeps returning 200. The agent reports healthy and every invocation fails. Hence 16 KB, and
hence `Http11Processor` pinned at INFO — it is the only logger that names the cause.

**No Alpine.** Playwright's driver is a Node binary linked against glibc. Connecting over CDP rather
than launching a browser does not avoid it, because `Playwright.create()` spawns that driver before
any connection is made. This image is Amazon Linux 2023 (or distroless/cc for the native build), at
roughly 150 MB over its siblings.

**Native images need help twice over.** Playwright binds its option and result types reflectively
through Gson and publishes no reachability metadata, so `BrowserRuntimeHints` registers the library
wholesale by *scanning* it — a hand-written list would go stale on the next upgrade and fail at the
first screenshot rather than at build time. And the driver itself cannot be unpacked from jars that
no longer exist, so `Dockerfile.native` lays it out at build time and `BrowserAgentApplication`
bridges `PLAYWRIGHT_DRIVER_DIR` onto the `playwright.cli.dir` property Playwright reads.

**OTLP metrics do not follow the traces endpoint.** The metrics registry defaults to a hardcoded
`localhost:4318/v1/metrics` that nothing listens on; left alone it logged a 23-line stack trace
13–14 times a minute — 86% of everything this runtime wrote to CloudWatch, enough to evict real
lines from any log check that reads a bounded number of events. `application.yaml` points it where
the spans already go.
