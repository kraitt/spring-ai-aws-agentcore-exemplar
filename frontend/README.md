# Customer Support Console

A web client for the supervisor agent: sign in with Amazon Cognito, hold a streaming
conversation with the deployed multi-agent system, and watch what AgentCore Memory learns about
you while you do it.

One Maven module produces one artifact. A Spring Boot backend-for-frontend serves the API, and
a React application bundled by Bun into that jar's static resources serves the interface.

```
                     same origin                    Bearer <access token>
  browser (React) ─────────────────▶ Spring BFF ──────────────────────────▶ AgentCore runtime
        ▲            /api/*  cookie      │                                    (supervisor)
        │                                ├──────────────────────────────────▶ Cognito
        └────────── text/event-stream ───┘        InitiateAuth · GetUser       user pool
                    (relayed verbatim)   │
                                         └──────────────────────────────────▶ AgentCore Memory
                                             ListEvents · ListMemoryRecords
                                             GetMemory (control plane)
```

## Contents

1. [Why there is a server here at all](#why-there-is-a-server-here-at-all)
2. [Prerequisites](#prerequisites)
3. [Running it](#running-it)
4. [Configuration](#configuration)
5. [HTTP API](#http-api)
6. [How the backend is put together](#how-the-backend-is-put-together)
7. [The streaming contract](#the-streaming-contract)
8. [How the interface is put together](#how-the-interface-is-put-together)
9. [AWS permissions](#aws-permissions)
10. [Tests](#tests)
11. [Project layout](#project-layout)
12. [Troubleshooting](#troubleshooting)
13. [What it does not do](#what-it-does-not-do)

## Why there is a server here at all

The obvious design — call the runtime straight from the page — does not work, and it is worth
knowing why before anyone tries to simplify it away.

The invocation carries `X-Amzn-Bedrock-AgentCore-Runtime-Session-Id`. That is not a
CORS-safelisted request header, so the browser sends a preflight `OPTIONS` first. And
`bedrock-agentcore.{region}.amazonaws.com` is an AWS data-plane endpoint built for SDK callers,
which does not answer a preflight with the headers the browser requires. The request never
leaves the page.

So something same-origin has to make the call. That is all this backend is for the conversation
path. It holds **no AWS credentials** on that path and grants no authority the customer does not
already have — every invocation carries the customer's own Cognito access token. Keeping those
tokens out of page JavaScript is a welcome consequence rather than the motive.

The memory panel is the one exception, and it is a deliberate one: reading AgentCore Memory is
an AWS-signed call, so `BedrockAgentCoreClient` does resolve the default credential chain. What
that identity must never do is decide *whose* memory is read — the actor comes from the HTTP
session and from nowhere else. See [`MemoryController`](src/main/java/com/amazonaws/guidance/customersupport/frontend/memory/MemoryController.java).

## Prerequisites

- **Java 25** and **Maven**
- **Bun 1.3** — the Maven build downloads a private copy into `ui/bun`; running `bun` directly
  needs one installed. Bun is both the package manager and the runtime here, so no separate
  Node install is required
- **A deployed guidance stack**, so `../scripts/deployment-outputs.json` exists
- **A test user in the Cognito pool** — `scripts/` creates these during deployment. The user
  needs a `custom:customer_id` attribute for the memory panel to have an actor to read under
- **AWS credentials** (any profile with the permissions [below](#aws-permissions)) — only for
  the memory panel. Sign-in and conversation work without them

## Running it

One artifact, both halves:

```bash
cd frontend
mvn spring-boot:run
```

Then open <http://localhost:8080>. The React bundle is built into the boot jar's static
resources during `generate-resources`, so there is nothing else to start.

To build the jar instead of running from source:

```bash
mvn package                 # builds the UI, runs both suites, produces target/frontend-1.0.0.jar
java -jar target/frontend-1.0.0.jar
```

### Developing the interface

Two processes, so the UI hot-reloads:

```bash
cd frontend && mvn spring-boot:run     # the API on :8080
cd frontend/ui && bun run dev          # the UI on :5173, proxying /api to :8080
```

The dev server proxies `/api` so the session cookie behaves exactly as it does in production —
same origin in development, same origin in the packaged jar, one set of cookie semantics to
reason about. It streams the proxied response rather than buffering it, so a streamed answer
still arrives token by token in development.

### From the repository root

`frontend` is a module of the root reactor, so `mvn package` at the root builds it too — and
pays for the bun download, `bun ci`, the bundle and the UI suite every time. Use
`-pl frontend` to build only this module, or `-DskipTests` when that is not what you want.

## Configuration

Everything deployment-specific is read from `deployment-outputs.json`, the file the deployment
script already writes. Nothing is hardcoded and nothing is defaulted; a missing required value
fails startup naming the file and the key, because every plausible guess produces a failure much
further from its cause.

| Key | Required | Used for |
| --- | --- | --- |
| `region` | yes | Which region the pool, runtime and memory live in |
| `stacks.CustomerSupportAssistantStack.userPoolClientId` | yes | `InitiateAuth`. The app client has no secret, so no `SECRET_HASH` is computed |
| `stacks.CustomerSupportAssistantStack.supervisorRuntimeArn` | yes | The runtime the conversation invokes |
| `stacks.CustomerSupportAssistantStack.memoryId` | no | The memory the panel reads. Absent means the panel reports itself unavailable; the conversation is unaffected |
| `stacks.CustomerSupportAssistantStack.supervisorModelId`, `.agentModelId` | no | The Bedrock models named under the composer. Absent means the line is not shown |

Point the application at a different file with:

```bash
mvn spring-boot:run -Dspring-boot.run.arguments=--frontend.deployment-outputs=/path/to/outputs.json
```

The rest lives in [`application.yaml`](src/main/resources/application.yaml), and three settings
there are load-bearing:

- **`spring.mvc.async.request-timeout: 300000`** — a supervisor turn fans out to sub-agents,
  each with a model round trip, so it routinely outlasts Tomcat's 30-second async default.
  Exceeding it aborts the stream part way through, which reads to the customer as a truncated
  reply rather than as an error.
- **`server.servlet.session.cookie`** — `HttpOnly`, `SameSite=Strict`, named `CSFRONTEND`.
  `secure` is deliberately left unset so Tomcat marks the cookie `Secure` exactly when the
  request arrived over HTTPS: local HTTP development keeps working without weakening a
  deployment that terminates TLS.
- **`server.servlet.session.timeout: 60m`** — how long an idle console stays signed in.

Client-side timeouts are in [`FrontendConfiguration`](src/main/java/com/amazonaws/guidance/customersupport/frontend/config/FrontendConfiguration.java):
10s to connect, 180s read. The read timeout bounds the *gap between chunks*, not the length of
the whole answer.

## HTTP API

Six endpoints, all under `/api`, all same-origin, all authenticated by the session cookie. No
response ever carries a token.

| Method | Path | Body | Answers |
| --- | --- | --- | --- |
| `POST` | `/api/login` | `{"username","password"}` | `200 {"username","conversationId","supervisorModelId","agentModelId"}`, `400` on blank input, `401` when the pool declines |
| `GET` | `/api/session` | — | `200 {"username","conversationId","supervisorModelId","agentModelId"}`, `401` when nobody is signed in |
| `POST` | `/api/logout` | — | `204`, whether or not there was a session |
| `POST` | `/api/chat` | `{"prompt"}` | `200 text/event-stream`, `400` on a blank prompt, `401`, `502` when the runtime is unreachable, or the runtime's own status and message |
| `POST` | `/api/conversation` | — | `200 {"conversationId"}`, `401` |
| `GET` | `/api/memory` | — | `200 MemoryView`, `401`, `503 {"reason"}` when memory cannot be read |

A few of those statuses encode decisions rather than conventions:

- **`/api/login` invalidates any existing session before creating a new one.** Reusing the
  session the browser arrived with would let an id captured before authentication remain valid
  after it.
- **`/api/chat` settles every reportable failure before the first byte goes out.** Once the
  stream opens the status is committed and the only way left to report anything is an error
  frame — which is why the token refresh and the single retry happen in the controller rather
  than inside the copier.
- **`/api/conversation` does not delete anything.** The turns already spoken stay in AgentCore
  Memory under the old session id; issuing a new id only stops the *next* turn from being
  related to them. That is exactly what makes the memory panel legible: the short-term half
  empties, the long-term half does not.
- **`/api/memory` distinguishes 200-with-nothing from 503-with-a-reason.** Collapsing them would
  let a missing IAM permission present itself as a customer the assistant has learned nothing
  about — a broken demonstration shown as a working one.

## How the backend is put together

Four packages, each with one job.

### `auth` — who is signed in

| Class | Responsibility |
| --- | --- |
| [`AuthController`](src/main/java/com/amazonaws/guidance/customersupport/frontend/auth/AuthController.java) | `/login`, `/session`, `/logout`. Its responses hold a username and a conversation id and nothing else |
| [`CognitoSignIn`](src/main/java/com/amazonaws/guidance/customersupport/frontend/auth/CognitoSignIn.java) | `USER_PASSWORD_AUTH` and `REFRESH_TOKEN_AUTH`. A challenge is treated as a sign-in failure naming the challenge — this application offers no way to answer one |
| [`CognitoTokens`](src/main/java/com/amazonaws/guidance/customersupport/frontend/auth/CognitoTokens.java) | The pool's tokens and their expiry. `expiresWithin` is what lets the chat path refresh *before* invoking |
| [`CustomerDirectory`](src/main/java/com/amazonaws/guidance/customersupport/frontend/auth/CustomerDirectory.java) | Reads `custom:customer_id` via `GetUser`, once at sign-in. Best-effort: a pool that holds none costs the memory panel, not the sign-in |
| [`UserSession`](src/main/java/com/amazonaws/guidance/customersupport/frontend/auth/UserSession.java) / [`SessionStore`](src/main/java/com/amazonaws/guidance/customersupport/frontend/auth/SessionStore.java) | The single session attribute, and the only place tokens are stored |

Two things here are easy to get wrong and expensive to debug:

- **The actor must be `custom:customer_id`.** The supervisor builds its `actor:session`
  conversation id from that attribute, and the actor half names every long-term namespace. An
  actor derived any other way addresses a namespace nothing has ever been written to, and the
  panel reports a customer the assistant remembers nothing about. The email is a particularly
  easy wrong answer: this pool uses it as an *alias*, and the pool's own username is a UUID.
- **`CognitoSignIn` and `AgentCoreMemory` have one constructor each, deliberately.** A second
  taking the id directly would be convenient for tests and would leave Spring with two
  candidates and no way to choose — which fails at startup, not at compile time, and in no unit
  test.

### `chat` — carrying a turn and streaming the answer

| Class | Responsibility |
| --- | --- |
| [`ChatController`](src/main/java/com/amazonaws/guidance/customersupport/frontend/chat/ChatController.java) | Refresh-if-expiring, invoke, one refresh-and-retry on 401/403, then hand the open response to the copier |
| [`AgentInvocation`](src/main/java/com/amazonaws/guidance/customersupport/frontend/chat/AgentInvocation.java) | Builds the `POST .../runtimes/{arn}/invocations?qualifier=DEFAULT` request and returns the response **still open** |
| [`AgentStream`](src/main/java/com/amazonaws/guidance/customersupport/frontend/chat/AgentStream.java) | Copies bytes to the browser, flushing after every read |
| [`ConversationId`](src/main/java/com/amazonaws/guidance/customersupport/frontend/chat/ConversationId.java) | Two UUIDs joined by a hyphen |

The three decisions worth knowing:

- **The response is handed back open.** A `RestClient.exchange` callback closes the response
  when it returns, so the status would only be readable once it was too late to act on it. That
  would make the refresh-and-retry impossible.
- **`JdkClientHttpRequestFactory` specifically**, not `ClientHttpRequestFactoryBuilder.detect()`.
  It reads with `BodyHandlers.ofInputStream`, so the body arrives as it is produced. A factory
  that buffered would defeat the streaming silently — the answer would still be correct, just
  delivered all at once at the end.
- **`ConversationId` generates two UUIDs, not one.** The runtime rejects a session id shorter
  than 33 characters with an HTTP 400 that mentions neither the session id nor the length. A
  single UUID is 36 characters and would pass, but only just.

Nothing in this package parses a frame. The bytes the runtime produced are the bytes the browser
receives; decoding SSE only to re-encode it would add a place for the two to disagree.

### `config` — what was deployed

[`DeploymentOutputsLoader`](src/main/java/com/amazonaws/guidance/customersupport/frontend/config/DeploymentOutputsLoader.java)
reads the JSON, [`DeploymentOutputs`](src/main/java/com/amazonaws/guidance/customersupport/frontend/config/DeploymentOutputs.java)
carries the four values, and [`FrontendConfiguration`](src/main/java/com/amazonaws/guidance/customersupport/frontend/config/FrontendConfiguration.java)
wires the clients. A blank value is treated as absent — it is what a half-finished deployment
leaves behind, and it would otherwise fail later as an unexplained 404 from the runtime.

Two client-construction details:

- **`CognitoIdentityProviderClient` is built with `AnonymousCredentialsProvider`.**
  `InitiateAuth` and `GetUser` are both unauthenticated APIs — they authenticate with the
  customer's own credentials and access token. Saying so explicitly stops the SDK from resolving
  whatever profile happens to be on the machine and giving this application an AWS identity it
  has no use for.
- **The injected `ObjectMapper` is Jackson 3's (`tools.jackson.databind`)**, which is what
  Spring Boot 4.1 autoconfigures. Jackson 2 is on the classpath because the AWS SDK depends on
  it, but has no bean — asking for `com.fasterxml.jackson.databind.ObjectMapper` would fail to
  start, and no unit test would catch it.

The `software.amazon.awssdk:signin` dependency in `pom.xml` is referenced by nothing. It is what
lets the default credentials chain resolve a profile using `login_session`, which the chain
otherwise skips with *"the 'signin' service module must be on the class path"*.

### `memory` — what AgentCore learned

| Class | Responsibility |
| --- | --- |
| [`MemoryController`](src/main/java/com/amazonaws/guidance/customersupport/frontend/memory/MemoryController.java) | `/memory`. Takes the actor from the session, never from the browser |
| [`AgentCoreMemory`](src/main/java/com/amazonaws/guidance/customersupport/frontend/memory/AgentCoreMemory.java) | `ListEvents` for the short-term half, `ListMemoryRecords` once per namespace for the long-term half |
| [`MemoryStrategies`](src/main/java/com/amazonaws/guidance/customersupport/frontend/memory/MemoryStrategies.java) | Asks `GetMemory` which strategies the resource declares, and caches the answer |
| [`MemoryNamespace`](src/main/java/com/amazonaws/guidance/customersupport/frontend/memory/MemoryNamespace.java) | Fills `{actorId}` and `{sessionId}` into a template, or declines |
| [`RecordContent`](src/main/java/com/amazonaws/guidance/customersupport/frontend/memory/RecordContent.java) | Makes one record readable, whatever shape the strategy wrote it in |

The two halves are genuinely different things, and the panel shows them apart on purpose. The
short-term half is the turns the runtime recorded under one session; they appear as soon as they
are spoken. The long-term half is what AgentCore extracted into a strategy's namespace in the
background; it appears some time after the turn that caused it, and not at all if nothing was
worth extracting. Starting a new conversation empties the first and leaves the second — which is
the clearest available statement of what the two are.

Four behaviours worth preserving:

- **Strategies are discovered, not declared.** AgentCore generates the ids and the CDK stack
  names the namespaces (`/facts/{actorId}`, `/preferences/{actorId}`,
  `/summaries/{actorId}/{sessionId}`), so both belong to the deployment. A strategy added to the
  stack reaches this panel with no change here; a copy kept in this application would go quietly
  out of date. This mirrors the supervisor's `agentcore.memory.long-term.auto-discovery`.
- **A strategy that has extracted nothing keeps its group, empty.** Dropping it would leave the
  panel unable to distinguish "nothing extracted yet" from "no such strategy" — and the first is
  the normal state for the minute after a conversation, which is exactly when someone is
  watching.
- **A namespace template with a placeholder that cannot be filled is skipped, not queried
  literally.** A literal `{orgId}` matches nothing and reaches the panel as an empty strategy.
- **Record shapes are normalised server-side.** `FactExtractor` writes a sentence.
  `PreferenceLearner` writes a JSON object whose `preference` field is the sentence. Anything
  unrecognised is passed through rather than dropped.

Failures are caught as `SdkException`, not as the service's own exception type: the failure a
local run hits first is *having no credentials*, which is raised before any request is made as
an `SdkClientException`. Catching only the service type would let that reach the browser as a
500 with no reason.

## The streaming contract

The supervisor emits Bedrock Converse frames wrapped in server-sent events. The backend relays
them byte for byte; [`converseStream.ts`](ui/src/api/converseStream.ts) decodes them.

| Frame | Meaning |
| --- | --- |
| `{"event":{"messageStart":…}}` | The answer is beginning |
| `{"event":{"contentBlockDelta":{"delta":{"text":…}}}}` | A fragment of the answer |
| `{"event":{"contentBlockStop":…}}` | The text block is closed |
| `{"event":{"screenshot":{"dataUrl","url","width","height"}}}` | A page the browser agent captured. Not a Converse frame — the image never passed through the model |
| `{"event":{"messageStop":…}}` | The answer completed |
| `{"error":…,"error_type":…}` | The answer failed. The only shape not wrapped in an `event` envelope |

Three properties of the wire format the Java test client learned the hard way, and which apply
here too:

1. A frame is `data:` followed by **optionally** one space. Spring's emitter omits it; the SSE
   specification allows it and strips it. Both have to parse.
2. A network chunk boundary can fall anywhere — mid-frame, and mid-UTF-8-sequence. Hence
   `TextDecoder` with `{ stream: true }` and a line buffer that holds back the tail.
3. Blank lines separate frames and carry nothing.

**An absent `messageStop` is meaningful.** The supervisor closes a failed stream with
`contentBlockStop` and an error frame, and deliberately sends no `messageStop` — that is how it
marks an answer incomplete without discarding the text it already sent. Reaching the end of the
stream without one is a failure that *keeps its text*. Discarding it would waste the flush the
supervisor performs specifically so it survives.

## How the interface is put together

React 19 with no router, no state library and no component framework. The two screens are states
rather than addresses; giving the login screen a URL would only invite someone to bookmark it.

```
ui/src/
├── main.tsx                  root, StrictMode
├── App.tsx                   login or conversation, chosen by the session check
├── api/
│   ├── client.ts             the five calls: session, login, logout, conversation, chat
│   ├── converseStream.ts     the SSE/Converse decoder
│   └── memory.ts             the memory read, with its own error type
├── auth/
│   ├── AuthContext.tsx       who is signed in. No token, nothing in storage
│   └── LoginScreen.tsx       split screen: technical field left, credential form right
├── chat/
│   ├── ChatScreen.tsx        header, transcript, composer, memory panel
│   ├── conversationReducer.ts  the turns, pure — no fetch, no timers, no React
│   ├── useConversation.ts    sends a turn, reads the stream, dispatches
│   ├── useMemory.ts          reads memory on open and on refresh, never on a timer
│   ├── MessageList.tsx       the transcript, pinned to the newest turn as it grows
│   ├── Message.tsx           one turn, plus any captured pages
│   ├── Waiting.tsx           the wait before the first word, as an instrument
│   ├── Composer.tsx          Enter sends, Shift+Enter breaks the line
│   ├── ModelInfo.tsx         which Bedrock models are answering
│   ├── StatusBar.tsx         user, conversation id, streaming dot
│   └── MemoryPanel.tsx       both halves, shown apart
├── ui/                       Button, Field
└── styles/                   tokens.css, global.css
```

State lives in exactly three places. `AuthContext` holds who is signed in — no token and nothing
persisted, because the session lives in an `HttpOnly` cookie the browser sends automatically, so
a reload is answered by asking the backend. `conversationReducer` holds the turns and is pure.
`useConversation` orchestrates one invocation at a time — the turns share a runtime session, so
overlapping them would interleave two answers into one conversation.

Details that encode a decision:

- **The blank `loading` state in `App.tsx` is deliberate.** The session check is one same-origin
  request; a spinner that flashes for 20 ms is worse than nothing. Its purpose is to stop a
  reload by someone already signed in from flashing the login screen.
- **`AuthContext` reports the same message for a rejected password and an unknown username.**
  Distinguishing them tells an attacker which usernames exist.
- **`useMemory` reads on open and on refresh, never on a timer.** Records appear in the
  background, so there is something to watch for — but polling would leave AWS calls running
  behind an idle panel, and asking again is one click. Its `onSessionExpired` is held in a ref
  so the hook's identity never changes; a caller passing an unmemoised callback would otherwise
  cause a request loop behind an open panel.
- **`MessageList` scrolls on the joined text lengths, not the turn count.** A streaming turn
  grows without the count changing.
- **`Waiting` measures against the wall clock, not per tick.** A backgrounded tab throttles the
  interval, and a count of ticks would come back reading a wait far shorter than the one the
  customer just sat through. It counts the time it can actually see rather than inventing
  "consulting the order system" — the stream carries no tool frames, so there is no honest way
  to name a stage.
- **`fetch` rather than `EventSource`.** An `EventSource` issues a GET and cannot carry a body,
  and the prompt has to be sent as one.

The look is set entirely by [`tokens.css`](ui/src/styles/tokens.css) — components reference
token names and never literal colours. Enterprise restraint in structure and density (hairline
borders, near-square corners, no ornament), one high-voltage accent spent only on things that
are actually live, and a monospace metadata layer that makes it read as an operator console
rather than a consumer chat product.

## AWS permissions

The conversation path needs **no** AWS identity. The memory panel needs one with:

| Action | Called by |
| --- | --- |
| `bedrock-agentcore:GetMemory` | `MemoryStrategies`, once, for the namespace templates |
| `bedrock-agentcore:ListEvents` | `AgentCoreMemory`, for the short-term half |
| `bedrock-agentcore:ListMemoryRecords` | `AgentCoreMemory`, once per resolved namespace |

Nothing else in this application has ever needed an AWS permission. Run it locally and the
credential chain resolves the developer's own profile, which is why a `403` here shows up as a
`503` in the panel carrying the service's message naming the denied action.

## Tests

```bash
cd frontend && mvn test          # the backend, and the UI suite via the Maven build
cd frontend/ui && bun test       # the UI alone
cd frontend/ui && bun run typecheck
```

The Maven build runs the UI suite in the `test` phase and the bundle in `generate-resources`,
so `mvn test` covers both halves. `bun test` is the faster loop while working on the interface.

The tests run on Bun's own runner against happy-dom, with Testing Library on top. Two things
follow from that, both of which bit during the migration from Vitest and are worth knowing
before writing a new test:

- **`mock.module` is process-wide.** Bun runs every test file in one runtime where Vitest gave
  each file its own, so a module swapped at file scope stays swapped for every file loaded
  afterwards. Apply mocks in `beforeAll` and undo them in `afterAll`; see
  [`ChatScreen.test.tsx`](ui/src/chat/ChatScreen.test.tsx).
- **There is no `stubGlobal`.** Swap the global by hand and restore it, for the same reason.

| Suite | Covers |
| --- | --- |
| `auth/*Test` | Sign-in, refresh, challenge handling, session invalidation, the customer-id lookup |
| `chat/AgentInvocationTest` | URL construction, the ARN's pre-encoding, the headers |
| `chat/AgentStreamTest` | That the copy actually streams |
| `chat/ChatControllerTest` | Refresh-before-invoke, refresh-and-retry, the statuses |
| `config/DeploymentOutputsLoaderTest` | Missing file, missing key, blank value, optional `memoryId` |
| `memory/*Test` | Both halves, empty strategies, unresolvable namespaces, record shapes, failure reporting |
| `FrontendApplicationTest` | That the context starts — the only place a Jackson 3 wiring mistake shows up |
| `ui/src/api/converseStream.test.ts` | The wire format, chunk boundaries, incomplete streams |
| `ui/src/chat/*.test.*` | The reducer, the memory hook, and the components |

Two of these encode decisions that are easy to undo by accident, and both are written to fail
rather than to pass quietly:

- **`AgentStreamTest.writesEachChunkBeforeTheSourceHasFinished`** — an implementation that reads
  the runtime's whole answer before writing it produces identical bytes and passes every other
  test in the module. This one withholds its second chunk until the first has reached the
  output, so a buffering copy deadlocks instead of passing.
- **`converseStream.test.ts`** — the supervisor marks an incomplete answer by sending
  `contentBlockStop` and an error frame with **no** `messageStop`. The partial text must be kept
  and shown as incomplete.

## Project layout

```
frontend/
├── pom.xml                            Spring Boot 4.1, Java 25, frontend-maven-plugin
├── src/main/java/…/frontend/
│   ├── FrontendApplication.java
│   ├── auth/                          sign-in, tokens, the session
│   ├── chat/                          invocation and streaming
│   ├── config/                        deployment outputs and bean wiring
│   └── memory/                        the AgentCore Memory read
├── src/main/resources/application.yaml
├── src/test/java/…                    87 backend tests
└── ui/                                the React application (see above)
    ├── package.json                   React 19, TypeScript 5.9, Bun for everything else
    ├── bun.lock                       committed; `bun ci` installs exactly this
    ├── bunfig.toml                    registers the DOM and the matchers before any test runs
    ├── scripts/                       build, dev server and preview - no bundler config file
    └── tsconfig.json                  strict, noUncheckedIndexedAccess, verbatimModuleSyntax
```

## Troubleshooting

| What you see | What it usually is |
| --- | --- |
| Startup fails: *"Deployment outputs not found"* | The stack has not been deployed, or you are not running from `frontend/`. Pass `--frontend.deployment-outputs=…` |
| Startup fails: *"carry no stacks.…userPoolClientId"* | A half-finished deployment. The message names the exact key |
| Sign-in fails for a user that exists | The app client may not allow `USER_PASSWORD_AUTH`, or the user is in `FORCE_CHANGE_PASSWORD` — a challenge is reported as a sign-in failure naming it |
| The answer arrives all at once at the end | Something is buffering. Check that `agentRequestFactory` is still the JDK factory, and that no proxy in front of the app strips `X-Accel-Buffering: no` |
| The answer is cut short at ~30s | `spring.mvc.async.request-timeout` has been lost or lowered |
| Every invocation returns 400 | The session id is under 33 characters, or the runtime is dropping the `Authorization` header — the AgentCore runtime drops it unless it is allowlisted, and a CDK redeploy wipes that fix |
| The memory panel says *"holds no custom:customer_id"* | The pool user is missing the attribute. Note the pool's username is a UUID and the email is only an alias |
| The memory panel reports a denied action | The local credentials lack one of the three `bedrock-agentcore` permissions above |
| The memory panel is empty but healthy | Normal for the first minute — extraction runs in the background after the turn that caused it. Press Refresh |

## What it does not do

Deliberately out of scope, and cheap to add later: a Dockerfile or CDK stack, conversation
history across browser sessions (AgentCore Memory already holds it server-side), sign-up and
password reset, the Cognito Hosted UI, paging through a long memory history, and rendering the
supervisor's delegation to sub-agents as distinct events — the stream carries assistant text and
screenshots only, so there is nothing yet to show.
