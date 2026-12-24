# Customer Support Console — the interface

The React application: a Cognito sign-in, a streaming conversation with the deployed supervisor
agent, and a panel showing what AgentCore Memory has learned about the customer while they talk
to it.

It is not a deployable thing on its own. Bun bundles it into
[`../target/classes/static`](../pom.xml), so the Spring boot jar serves the API and the interface
as one artifact. The backend it talks to — and why there is a backend at all — is documented in
[`../README.md`](../README.md); this file covers the browser half.

React 19, TypeScript 5.9, and Bun for everything else — package manager, runtime, bundler, dev
server and test runner. **No router, no state library, no component framework, no CSS
framework, and no bundler config file.**

## Contents

1. [Running it](#running-it)
2. [How it fits together](#how-it-fits-together)
3. [Layout](#layout)
4. [Where state lives](#where-state-lives)
5. [The API layer](#the-api-layer)
6. [The streaming contract](#the-streaming-contract)
7. [The life of a turn](#the-life-of-a-turn)
8. [Components](#components)
9. [The design system](#the-design-system)
10. [Accessibility](#accessibility)
11. [Tests](#tests)
12. [The build](#the-build)
13. [Conventions](#conventions)
14. [Extending it](#extending-it)
15. [Troubleshooting](#troubleshooting)
16. [What it does not do](#what-it-does-not-do)

## Running it

The interface needs the backend, because every call it makes is same-origin and cookie-borne.
Two processes, so it hot-reloads:

```bash
cd frontend && mvn spring-boot:run     # the API on :8080
cd frontend/ui && bun run dev          # the UI on :5173, proxying /api to :8080
```

Then open <http://localhost:5173>. The dev server proxies `/api` to the backend, which keeps the
session cookie same-origin in development exactly as it is in the packaged jar — one set of
cookie semantics to reason about rather than two. It hands the proxied response back as it
arrives rather than collecting it, so a streamed answer still lands token by token.

To see it as it actually ships, run only `mvn spring-boot:run` and open <http://localhost:8080>:
the bundle is built during `generate-resources`, so it is already inside the jar's static
resources.

| Command | Does |
| --- | --- |
| `bun install` | Installs dependencies, updating `bun.lock` if `package.json` moved |
| `bun ci` | Installs exactly what `bun.lock` pins, failing on drift — what the Maven build runs |
| `bun run dev` | Dev server on :5173 with hot reload, `/api` proxied to :8080 |
| `bun run build` | Production bundle into `../target/classes/static` |
| `bun run preview` | Serves the built bundle — without the backend, so `/api` 404s |
| `bun test` | The suite, once |
| `bun test --watch` | The suite, watching |
| `bun run typecheck` | `tsc --noEmit` across `src`, `test` and `scripts` |

`bun run build` does **not** typecheck — the bundler transpiles rather than type-checks, so
`bun run typecheck` is a separate gate. Run it before pushing; the Maven build does not run it
either.

There is no bundler configuration file. What Vite's config used to hold now lives in
[`scripts/build.ts`](scripts/build.ts) and [`scripts/dev.ts`](scripts/dev.ts) as ordinary code,
and the test environment is set up in [`bunfig.toml`](bunfig.toml) and
[`test/setup.ts`](test/setup.ts).

### If you have no Bun installed

The Maven build downloads a private copy into `bun/`. Borrow it rather than installing one:

```bash
PATH="$PWD/bun:$PATH" bun test
```

`bun/` is build output, not source. `bun.lock`, by contrast, is committed — it is what `bun ci`
reads, so the jar is built from the dependency set that was reviewed.

## How it fits together

```
  browser                          same origin              Bearer <access token>
  ┌──────────────────┐  /api/*  ┌─────────────┐  ──────────────────────────▶ AgentCore runtime
  │ AuthContext      │ ────────▶│             │                                (supervisor)
  │  session cookie  │  cookie  │ Spring BFF  │  ──────────────────────────▶ Cognito user pool
  │                  │          │             │  ──────────────────────────▶ AgentCore Memory
  │ useConversation  │ ◀────────│             │
  │  readConverse    │  text/event-stream, relayed verbatim
  │  Stream          │
  └──────────────────┘
```

Three properties of that picture are load-bearing:

- **No token ever reaches this code.** The session lives in an `HttpOnly` cookie the browser
  attaches by itself. `AuthContext` holds a username and a conversation id and nothing else;
  nothing is written to `localStorage` or `sessionStorage`. A page reload is answered by *asking
  the backend* (`GET /api/session`), not by reading anything back out of JavaScript.
- **The SSE bytes are the runtime's own.** The backend copies them through without decoding, so
  [`converseStream.ts`](src/api/converseStream.ts) parses the wire format the supervisor
  actually emits.
- **The browser never names a customer.** The memory read sends no actor — the backend derives it
  from the session, so the page cannot ask for somebody else's memory.

## Layout

```
ui/
├── index.html                  the shell; #root and the module script
├── bunfig.toml                 preloads the DOM and matchers for the test runner
├── scripts/
│   ├── build.ts                bundle → ../target/classes/static
│   ├── dev.ts                  dev server on :5173, /api proxied to :8080
│   ├── fonts.ts                emits the two families as static files, not inlined
│   └── preview.ts              serves the built bundle with no backend behind it
├── tsconfig.json               strict, noUncheckedIndexedAccess, verbatimModuleSyntax
├── test/setup.ts               registers the jest-dom matchers
├── bun.lock                    the pinned dependency set; committed, read by `bun ci`
├── bun/                        Bun downloaded by Maven (build output, not source)
└── src/
    ├── main.tsx                createRoot in StrictMode
    ├── App.tsx                 login or conversation, chosen by the session check
    ├── api/
    │   ├── client.ts           session · login · logout · conversation · chat
    │   ├── converseStream.ts   the SSE/Converse decoder
    │   └── memory.ts           the memory read, with its own error type
    ├── auth/
    │   ├── AuthContext.tsx     who is signed in
    │   └── LoginScreen.tsx     split screen: technical field left, credential form right
    ├── chat/
    │   ├── ChatScreen.tsx      header · transcript · composer · memory panel
    │   ├── conversationReducer.ts  the turns, pure
    │   ├── useConversation.ts  sends a turn, reads the stream, dispatches
    │   ├── useMemory.ts        reads memory on open, on refresh, and every 10 s while open
    │   ├── MessageList.tsx     the transcript, pinned to the newest turn
    │   ├── Message.tsx         one turn, plus any pages captured while answering
    │   ├── Waiting.tsx         the wait before the first word, as an instrument
    │   ├── Composer.tsx        Enter sends, Shift+Enter breaks the line
    │   ├── ModelInfo.tsx       which Bedrock models are answering
    │   ├── StatusBar.tsx       live state, conversation id
    │   └── MemoryPanel.tsx     both halves of memory, shown apart
    ├── ui/                     Button, Field, Mark — the whole component library
    └── styles/
        ├── tokens.css          the visual system, in one place
        └── global.css          reset, fonts, .label, .mono, .cursor
```

Each component owns a sibling `.css` file it imports itself, so deleting a component deletes its
styles. Only `global.css` and `tokens.css` are global, and only `main.tsx` imports them.

**There is no router.** The two screens are states rather than addresses: giving the login screen
a URL would only invite someone to bookmark it. `App.tsx` picks between them on the outcome of
one session check.

## Where state lives

Three places, and nowhere else.

| Holder | Holds | Shape |
| --- | --- | --- |
| [`AuthContext`](src/auth/AuthContext.tsx) | `session`, `status`, `error` | Context, read via `useAuth()` |
| [`conversationReducer`](src/chat/conversationReducer.ts) | The turns | Pure reducer — no fetch, no timers, no React |
| [`useMemory`](src/chat/useMemory.ts) | What memory holds | Local to the panel; discarded when it shuts |

[`useConversation`](src/chat/useConversation.ts) is the orchestration between the network and the
reducer. It holds only two things itself: a `streaming` flag for the interface, and an
`inFlight` ref that admits one invocation at a time — the turns share one AgentCore runtime
session, so overlapping them would interleave two answers into one conversation.

Decisions in here that are easy to undo by accident:

- **The blank `loading` state in [`App.tsx`](src/App.tsx) is deliberate.** The session check is a
  single same-origin request, and a spinner that flashes for 20ms is worse than nothing. The
  state exists so a reload by someone already signed in does not flash the login screen on the
  way to their conversation.
- **`AuthContext` reports the same message for a rejected password and an unknown username.**
  Distinguishing them tells an attacker which usernames exist.
- **The reducer ignores an action naming a turn that is not there**, and returns the *original*
  array when nothing matched. A late frame from an abandoned stream is a real possibility; it
  should be ignored, not allowed to take down the interface or trigger a re-render.
- **`useMemory` holds `onSessionExpired` in a ref** so the hook's identity never changes. Its
  open-effect fires on that identity, and a caller passing an unmemoised callback would otherwise
  re-run it every render — a request loop behind an open panel, caused by nothing the panel did.
- **`useMemory` clears the memory as well as setting the reason when a read fails**, so a failed
  refresh cannot leave the previous answer on screen looking current.

## The API layer

[`client.ts`](src/api/client.ts) makes five calls; [`memory.ts`](src/api/memory.ts) makes the
sixth. All are `credentials: 'same-origin'`, all under `/api`, none carries a token.

| Function | Call | Returns / throws |
| --- | --- | --- |
| `fetchSession()` | `GET /api/session` | `Session`, or `null` on 401 |
| `signIn(username, password)` | `POST /api/login` | `Session`; `UnauthenticatedError` on 401 |
| `signOut()` | `POST /api/logout` | Nothing, and never throws |
| `newConversation()` | `POST /api/conversation` | The new conversation id |
| `openChat(prompt, signal?)` | `POST /api/chat` | The response body, **unread** |
| `fetchMemory()` | `GET /api/memory` | `Memory`; `MemoryUnavailableError` on 503 |

Three error types, and the distinctions between them are the point:

| Type | Means | The interface's answer |
| --- | --- | --- |
| `UnauthenticatedError` | The session has gone | Return to the login screen |
| `RequestFailedError` | The backend answered, but not with what was asked for | Show it on the turn |
| `MemoryUnavailableError` | Memory could not be *read* | Show the reason in the panel |

`fetchSession` returning `null` rather than throwing matters: "nobody is signed in" is the normal
first visit and must not be reported as an error. `MemoryUnavailableError` exists for the same
reason in reverse — an unreadable memory rendered as an empty one is a broken demonstration
presented as a working one, which is the single failure this panel must not have.

**`fetch` rather than `EventSource`.** An `EventSource` issues a GET and cannot carry a body, and
the prompt has to be sent as one. That is why the decoding below is hand-written rather than
handled by the browser.

## The streaming contract

[`converseStream.ts`](src/api/converseStream.ts) turns the response body into an async generator
of typed events:

```ts
for await (const event of readConverseStream(body)) { … }
```

| Frame on the wire | Decoded event |
| --- | --- |
| `{"event":{"messageStart":…}}` | `{ type: 'messageStart' }` |
| `{"event":{"contentBlockDelta":{"delta":{"text":…}}}}` | `{ type: 'delta', text }` |
| `{"event":{"contentBlockStop":…}}` | `{ type: 'contentBlockStop' }` |
| `{"event":{"screenshot":{dataUrl,url,width,height}}}` | `{ type: 'screenshot', … }` |
| `{"event":{"messageStop":…}}` | `{ type: 'messageStop' }` |
| `{"error":…,"error_type":…}` | `{ type: 'error', message, errorType }` |

Five properties of the format, each of which cost somebody an afternoon:

1. **A frame is `data:` followed by *optionally* one space.** Spring's emitter omits the space;
   the SSE specification allows it and strips it. Both have to parse — and exactly one leading
   space belongs to the framing, so any beyond it are the answer's own whitespace and are kept.
2. **A chunk boundary can fall anywhere** — mid-frame, and mid-UTF-8-sequence. Hence
   `TextDecoder` with `{ stream: true }`, which holds a partial multi-byte character back until
   its remaining bytes arrive rather than emitting a replacement character, and a line buffer
   that keeps whatever followed the last newline.
3. **A stream can end without a trailing newline**, so the buffer is flushed and decoded once
   the reader is done.
4. **A malformed payload is skipped, not thrown.** One unreadable frame should not discard an
   answer that is otherwise arriving perfectly well.
5. **The error frame is the one shape not wrapped in an `event` envelope.**

**An absent `messageStop` is meaningful, not an oversight.** The supervisor closes a failed
stream with `contentBlockStop` and an error frame and deliberately sends *no* `messageStop` —
that is how it marks an answer incomplete without discarding the text it already sent. Reaching
the end of the stream without one is a failure that **keeps its text**. `useConversation` handles
this explicitly, and with different wording depending on whether any text arrived first:

| What happened | Reported as |
| --- | --- |
| Error frame | The supervisor's own message and `error_type` |
| Ended with text but no `messageStop` | *"The answer was cut short before it finished."* |
| Ended with nothing at all | *"The supervisor closed the connection without answering."* |

The `screenshot` frame is not a Converse frame. The supervisor's browser tool captures pages the
model never sees, and sends each one between the text block closing and the message stopping, so
the image can be shown *beside* the answer rather than described in it. Only `dataUrl` is
required — the rest is caption material, and a frame missing it is still worth showing.

## The life of a turn

```
Composer.onAsk(prompt)
        │
        ▼
useConversation.ask(text)                        inFlight = true, streaming = true
        │
        ├─ dispatch { ask }        ──▶ user turn appended, status complete
        ├─ dispatch { answering }  ──▶ assistant turn appended, status streaming, text ''
        │
        ├─ openChat(text) ─────────────────────▶ POST /api/chat
        │
        └─ for await (readConverseStream(body))
             ├─ delta      ──▶ dispatch { delta }       text grows, view follows it
             ├─ screenshot ──▶ dispatch { screenshot }  appended in arrival order
             ├─ error      ──▶ dispatch { failed }      keeps the text already streamed
             └─ messageStop──▶ dispatch { complete }
                    │
                    ▼
             no messageStop and no error ──▶ dispatch { failed, IncompleteStream }
                    │
                    ▼
                                                 inFlight = false, streaming = false
```

`UnauthenticatedError` is the one exception to that path: the backend has already refreshed the
token and retried by the time it reaches here, so it means the customer must sign in again.
`useConversation` calls `onSessionExpired` and returns without dispatching a failure — there is
no point writing an error onto a transcript that is about to be replaced by the login screen.

A `TurnStatus` of `failed` with empty text is how "failed before saying anything" is represented.
The interface tells the two apart by looking, which is one fewer state than naming it separately
would cost.

**`New` (`POST /api/conversation`) does not delete anything.** The turns already spoken stay in
AgentCore Memory under the old session id; a new id only stops the *next* turn from being related
to them. That is exactly what makes the memory panel legible — the short-term half empties, the
long-term half does not. A failed reset leaves the transcript alone, because clearing it while
the backend still holds the old id would mislead.

## Components

| Component | Does | Worth knowing |
| --- | --- | --- |
| [`App`](src/App.tsx) | Login or conversation | Renders `null` while the session check is in flight, on purpose |
| [`LoginScreen`](src/auth/LoginScreen.tsx) | Credentials | Clears the password on failure so a retry starts from a known state |
| [`ChatScreen`](src/chat/ChatScreen.tsx) | Header, transcript, composer, panel | The panel takes its own column beside the transcript, so it never covers the answer; below 880px it lies over the transcript instead |
| [`MessageList`](src/chat/MessageList.tsx) | The transcript | Scrolls on the joined text *lengths*, not the turn count — a streaming turn grows without the count changing |
| [`Message`](src/chat/Message.tsx) | One turn | No bubbles: a rule down the left edge marks the supervisor, and becomes the accent while it writes |
| [`Waiting`](src/chat/Waiting.tsx) | The wait before the first word | Measures against the wall clock, and stays quiet for the first 2s |
| [`Composer`](src/chat/Composer.tsx) | Where a turn is typed | Enter sends, Shift+Enter breaks the line; starts at three lines and grows; disabled while streaming |
| [`ModelInfo`](src/chat/ModelInfo.tsx) | Which Bedrock models are answering | One id when every agent shares it, both when the supervisor and specialists differ, nothing when the deployment recorded neither |
| [`StatusBar`](src/chat/StatusBar.tsx) | Live state, conversation | Shows the conversation id because it is the handle that correlates with CloudWatch |
| [`MemoryPanel`](src/chat/MemoryPanel.tsx) | Both halves of memory | Shows them apart, and an empty strategy keeps its group |
| [`Button`](src/ui/Button.tsx) | `primary` \| `quiet`, `default` \| `small` | The only button in the system; a quiet button with `aria-pressed` is a toggle |
| [`Field`](src/ui/Field.tsx) | A labelled input | `useId` ties label to input |
| [`Mark`](src/ui/Mark.tsx) | The product mark | Decorative: the product name always sits beside it |

Two of these carry more thought than their size suggests.

**`Waiting`** exists because a static "Thinking…" says nothing after the first second. The only
things anyone wants to know during a long wait are whether it is still moving and how long it has
been, so it reads as an instrument: the word, a scanning bar on the same 1.1s beat as the
streaming cursor, and a clock that appears once the wait is worth noticing. It counts the time it
can actually see rather than inventing *"consulting the order system"* — the stream carries no
tool frames, so there is no honest way to name a stage. The wall-clock measurement is not
pedantry: a backgrounded tab throttles the interval, and counting ticks would report a wait far
shorter than the one the customer just sat through.

**`MemoryPanel`** shows the two halves as what they are rather than merging them. The short-term
half is the turns the runtime recorded under this session; they appear as soon as they are
spoken. The long-term half is what AgentCore extracted into a strategy's namespace in the
background; it appears some time *after* the turn that caused it, and not at all if nothing was
worth extracting. A strategy that has extracted nothing keeps its group with a sentence saying
so — without it, an empty group reads as a feature that does not work, and that is the normal
state for the first minute after a conversation, which is exactly when someone is watching.

## The design system

The whole look is set by [`tokens.css`](src/styles/tokens.css). **Components reference token
names and never literal colours**, so the system is retuned from one file.

The direction is a calm, credible enterprise tool: white reading surfaces on a cool grey frame,
sentence-case Inter for every word a person reads, monospace kept for the identifiers an
engineer copies (session ids, namespaces, addresses, error types), and one deep navy that
carries the brand on the sign-in panel and the product mark.

| Group | Tokens |
| --- | --- |
| Surfaces | `--canvas` `--surface` `--surface-sunken` |
| Lines | `--line` `--line-strong` |
| Text | `--text` `--text-muted` `--text-faint` |
| Brand | `--brand` `--brand-text` `--brand-text-muted` `--brand-line` |
| Accent | `--accent` `--accent-hover` `--accent-dim` `--accent-ghost` `--on-accent` |
| Danger | `--danger` `--danger-line` `--danger-ghost` |
| Shape | `--radius-sm` (4px) `--radius` (6px) `--radius-lg` (10px) |
| Depth | `--shadow-raised` `--shadow-overlay` |
| Type | `--font-sans` `--font-mono`, `--text-xs` … `--text-2xl` |
| Space | `--space-1` … `--space-12`, `--column` `--memory-width` `--header-height` |

Three rules hold it together:

- **The accent is rare.** It goes on the primary action, on focus, and on live state — the
  streaming cursor, the responding dot. Nothing decorative uses it; the brand colour is the navy.
- **Never pure black ink, and white only where something is read.** The header, transcript and
  sign-in form are white; the canvas around them, and the secondary memory pane, are a cool
  grey. The neutrals carry a blue cast so the greys sit under the accent rather than fighting
  it. Every text token clears WCAG AA on every surface.
- **Radius and shadow follow hierarchy.** Chips 4px, controls 6px, containers 10px. Only the
  composer floats, so only it has `--shadow-raised`; the memory pane takes `--shadow-overlay`
  only when a narrow window lays it over the transcript.

`global.css` provides the three utility classes used throughout: `.label` (a small sentence-case
label for metadata such as a turn's role), `.mono` (for identifiers), and `.cursor` (a solid
block, not a caret, because it has to read as *"the machine is still writing"* at a glance).

The interface is light-only — `index.html` declares `color-scheme: light` and there is no dark
palette. Fonts are self-hosted through `@fontsource-variable`, so nothing is fetched from a CDN
at runtime.

## Accessibility

| Concern | How it is handled |
| --- | --- |
| Streaming answers | The turn is `aria-live="polite"` only while streaming |
| The ticking clock | `aria-hidden` — a figure changing every second would be announced every second inside that live region |
| Errors | `role="alert"` on the turn error and the sign-in error |
| Labels | `Field` ties label to input with `useId`; the composer and the memory close button carry `aria-label`, and the composer's keyboard hint is its `aria-describedby` |
| Screenshots | `alt` names the address captured, or says a page was captured when there is none |
| Focus | Always visible, always the accent — a support console gets driven from the keyboard |
| Motion | `prefers-reduced-motion` stops the cursor blink and every transition |
| Decoration | The product mark is `aria-hidden`; the product name always sits beside it. The memory toggle carries `aria-pressed` |

## Tests

```bash
bun test                # 76 tests, 10 files, ~1s
bun test --watch
bun run typecheck
```

Bun's test runner with happy-dom and Testing Library. `bunfig.toml` preloads
[`test/setup.ts`](test/setup.ts), which registers the DOM globals, extends `expect` with the
jest-dom matchers and cleans up rendered trees between tests — the job Vitest's
`environment: 'jsdom'`, `globals: true` and `setupFiles` used to do. `mvn test` in `../` runs
this suite too, so the Maven build fails when the interface does.

Two differences from Vitest are worth knowing before writing a test, because both produce
failures that look like the code is broken when it is not:

- **`mock.module` is process-wide.** Every file shares one runtime, where Vitest gave each file
  its own, so a module swapped at file scope stays swapped for every file loaded after it —
  which is how a mocked `fetchMemory` ends up inside `api/memory.test.ts`. Apply mocks in
  `beforeAll`, undo them in `afterAll`, and snapshot the real exports before either, since the
  namespace object follows the mock once applied. [`useMemory.test.ts`](src/chat/useMemory.test.ts)
  is the worked example.
- **There is no `vi.stubGlobal`.** Swap the global by hand and restore it in `afterEach`, for
  the same reason — see [`api/memory.test.ts`](src/api/memory.test.ts).

`jest.fn`, `jest.useFakeTimers` and `jest.advanceTimersByTime` all behave as their Vitest
counterparts did, so the rest of the suite reads much as it did before.

| Suite | Tests | Covers |
| --- | --- | --- |
| [`api/converseStream.test.ts`](src/api/converseStream.test.ts) | 13 | The wire format: both `data:` spellings, frames split across chunks, a multi-byte character split across chunks, carriage returns, malformed payloads, no trailing newline, screenshots, incomplete streams |
| [`api/memory.test.ts`](src/api/memory.test.ts) | 4 | Both halves; unreadable vs. empty; the reason carried through; expiry |
| [`chat/conversationReducer.test.ts`](src/chat/conversationReducer.test.ts) | 11 | Ordering, delta accumulation, keeping text on failure, unknown ids, immutability, screenshots |
| [`chat/useMemory.test.ts`](src/chat/useMemory.test.ts) | 6 | Shut panel reads nothing; open reads; refresh; failure; expiry handed back |
| [`chat/MemoryPanel.test.tsx`](src/chat/MemoryPanel.test.tsx) | 12 | Groups, namespaces, categories, clamped rows, the empty-strategy sentence, unavailability |
| [`chat/Message.test.tsx`](src/chat/Message.test.tsx) | 11 | Roles, the wait, the cursor, partial answers marked incomplete, captured pages |
| [`chat/Waiting.test.tsx`](src/chat/Waiting.test.tsx) | 6 | The quiet period, counting, minutes, the announcement, cleanup |
| [`auth/LoginScreen.test.tsx`](src/auth/LoginScreen.test.tsx) | 5 | Validation, trimming, and that the password never reaches the accessible markup |
| [`chat/Composer.test.tsx`](src/chat/Composer.test.tsx) | 4 | Empty prompts, trimming, Enter vs. Shift+Enter, disabled while streaming |
| [`chat/ChatScreen.test.tsx`](src/chat/ChatScreen.test.tsx) | 4 | The panel starts open, leaves the conversation in place, shuts, and toggles back |

Two conventions worth keeping:

- **Tests are named as sentences about behaviour** — *"keeps the text already streamed when the
  turn fails"* — not after the function they call. A test named after a function tells you
  nothing when it fails.
- **Behaviour, not implementation.** Queries are by role, label and text; the only `data-testid`
  in the codebase are the streaming cursor and the elapsed clock, both of which are
  presentational and have no accessible name by design.

`converseStream.test.ts` is the suite to be most careful with. It encodes the incomplete-stream
contract — `contentBlockStop` plus an error frame with **no** `messageStop`, partial text kept
and shown as incomplete — which is the behaviour most likely to be "simplified" away by someone
who assumes a missing `messageStop` is a bug in the supervisor.

## The build

[`scripts/build.ts`](scripts/build.ts) writes to `../target/classes/static`, clearing it first:
the directory sits outside the UI root, inside Maven's `target/`, so nothing else is going to
clean it at the right moment.

It passes three things the defaults get wrong for a production bundle:

| Setting | Why |
| --- | --- |
| `define: process.env.NODE_ENV = "production"` and `conditions: ['production']` | Without both, React resolves its **development** build — dev-only warnings, the slower reconciler, and about 200 kB more than it needs |
| `env: 'disable'` | Nothing from the build environment is inlined into a bundle the browser downloads |
| `minify` | As Vite did |

Fonts are the one place this build does something Vite did not have to. Bun's CSS bundler
inlines every `url()` it can resolve as a base64 data URI and offers no flag to stop it, which
for `@fontsource` is the wrong trade: those packages ship one subset per script behind a
`unicode-range`, so a browser normally fetches only the subsets it actually renders. Inlined,
all of them land in one render-blocking stylesheet — around 420 kB against the 11 kB of real
CSS this app has. So [`scripts/fonts.ts`](scripts/fonts.ts) copies the families out as plain
files and links them from the built HTML, and `src/styles/global.css` deliberately does not
import them. The dev server, where none of this matters, imports them normally behind a
`NODE_ENV` check the production build folds away.

The Maven module drives bun through `frontend-maven-plugin`, which has first-class `install-bun`
and `bun` goals:

| Phase | Runs |
| --- | --- |
| `generate-resources` | Downloads Bun v1.3.14 into `bun/`, then `bun ci`, then `bun run build` → `target/classes/static` |
| `test` | `bun run test` |

The first three executions declare no phase, so they take the plugin's default of
`generate-resources` and run in declaration order.

`bun ci` rather than `bun install`: it installs the versions `bun.lock` pins and fails when
`package.json` has drifted from it, so a packaged jar can only contain the dependency set that
was committed. Use `bun install` locally when you mean to move a version.

Bun is its own JavaScript runtime, bundler and test runner, so the build downloads no Node and
there is no bundler or test-runner dependency in `package.json` at all — `react`, `react-dom`,
the two font families, and TypeScript and the testing libraries in `devDependencies`.

So `mvn package` in `../` produces one jar containing the API and the interface, and pays for the
Bun download, the install, the build and this suite every time. `mvn -pl frontend` from the
repository root builds only this module.

## Conventions

- **TypeScript is strict**, plus `noUncheckedIndexedAccess`, `noUnusedLocals`,
  `noUnusedParameters`, `noFallthroughCasesInSwitch`, `verbatimModuleSyntax` and
  `isolatedModules`. Type-only imports must say `import type` — `verbatimModuleSyntax` enforces
  it rather than leaving it to taste.
- **No `any`, and network payloads are narrowed rather than asserted** where their shape is not
  guaranteed. `converseStream.ts` decodes `unknown` field by field, because the frames come off a
  wire; `client.ts` casts its JSON, because those shapes are the backend's own contract and are
  tested on that side.
- **Comments explain decisions, not mechanics.** The house style is a doc comment saying why the
  code is shaped as it is and what breaks if it is changed. Anything that reads as a plausible
  simplification but is load-bearing should carry the reason it is not.
- **One component, one CSS file, imported by the component.**
- **No dependency is added without a reason that survives being written down.** The runtime
  dependencies are React, React DOM and two fonts.

## Extending it

**A new frame type from the supervisor.** Add the variant to `ConverseEvent`, decode it in
`decodeFrame`, add a case to `useConversation`'s loop, add an action and a case to the reducer,
then render it in `Message`. Test the decoder first — that is where the wire format's surprises
live.

**A new screen.** `App.tsx` picks between screens on auth status. Adding a third means either
extending that condition or, if the screens become addressable, introducing a router — at which
point the reasoning at the top of `App.tsx` should be revisited rather than deleted.

**A new backend call.** Put it in `api/`, use `credentials: 'same-origin'`, and translate 401 to
`UnauthenticatedError` so the interface returns to the login screen by the same path as
everything else.

**Retuning the look.** `tokens.css` only. If a change needs a literal colour in a component, the
token set is missing one.

## Troubleshooting

| What you see | What it usually is |
| --- | --- |
| The login screen with no styling, or fonts missing | The dev server was started outside `ui/`, so `@fontsource-variable` did not resolve |
| Every `/api` call 404s in dev | The backend is not running on :8080, or you opened :5173 having started `bun run preview` instead of `bun run dev` |
| Signed in, then instantly back at login | The session cookie is not being sent — check you are on :5173 through the dev proxy and not calling :8080 directly from :5173 |
| The answer arrives all at once at the end | Something upstream is buffering; the decoder cannot cause this. See the backend README's note on the JDK request factory |
| The answer stops at ~30s | The backend's `spring.mvc.async.request-timeout`, not the interface |
| *"The supervisor closed the connection without answering"* | The stream ended with no text and no `messageStop`. The reason is in the runtime's CloudWatch logs — correlate on the conversation id in the status bar |
| The memory panel says memory could not be read | The backend's credentials lack a `bedrock-agentcore` permission; the panel shows the service's own message |
| The memory panel is healthy but empty | Normal for the first minute — extraction runs in the background after the turn. The panel reads again every 10 seconds while open, or press Refresh |
| `bun: command not found` | Use the Maven-downloaded copy: `PATH="$PWD/bun:$PATH" bun test` |
| A test fails only in the full run, and passes on its own | Another file's `mock.module` is still in force — mocks are process-wide. See the note under [Tests](#tests) |
| `expect(...).toBeInTheDocument is not a function` | `bunfig.toml`'s preload did not run. It is skipped by `--isolate`, which gives each file a fresh global the matchers were never registered on |
| `bun ci` fails on a lockfile mismatch | `package.json` moved without `bun.lock`. Run `bun install` and commit the updated lockfile |
| `[ERROR] 76 pass` / `[ERROR] 0 fail` in a **passing** Maven build | Cosmetic, and the most alarming-looking line in a green build. Bun writes the script echo and the whole test summary to stderr, and `frontend-maven-plugin` logs anything on stderr at ERROR. Judge the build by `BUILD SUCCESS` and by `fail`'s count |
| Fonts render as the system default in the built app | `fonts/` did not make it next to `index.html` — check `scripts/fonts.ts` ran; the bundle does not carry the fonts itself |
| The build fails clearing the output directory | `../target` is missing or unwritable; run the Maven build once |

## What it does not do

Deliberately out of scope: **cancelling a turn in flight** (`openChat` accepts an `AbortSignal`,
but nothing passes one — the composer disables instead), conversation history across browser
sessions (AgentCore Memory already holds it server-side), sign-up and password reset, the Cognito
Hosted UI, markdown rendering of answers, paging through a long memory history, a dark theme,
and showing the supervisor's delegation to sub-agents as distinct events — the stream carries
assistant text and screenshots only, so there is nothing yet to show.
