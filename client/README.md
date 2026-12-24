# Supervisor Test Client

A command-line harness that exercises the **deployed** customer support system: it signs in as a
real Cognito customer, invokes the agents through their AgentCore runtimes, reads what they left
in CloudWatch, and reports a verdict with an exit code.

```
                          ┌─▶ CloudFormation ── stack outputs ──▶ test-config.json
                          │
this jar ── Cognito ──▶ JWT ── Bearer ──▶ AgentCore runtime ──▶ sub-agents ──▶ Gateways
                          │                     │
                          └─▶ CloudWatch Logs ◀─┘ (what the agent actually did)
```

Nothing here is mocked and nothing is deployed by it. Every check is a statement about a
deployment that already exists.

## One jar, one flag, one mode

The jar has **25 modes plus a default**. Every mode is a Spring `CommandLineRunner` that stands
aside unless its own flag is on the command line, so a run does exactly one thing. Give no flag
and you get the scenario harness — the mode that asks the supervisor real questions.

Arguments use Spring's `--key=value` form, not a space-separated one, so `ApplicationArguments`
parses them directly. `--agent order` is not the same as `--agent=order`.

The exit code is the point: `main` wraps the run in `SpringApplication.exit` so the status each
mode reports actually reaches the shell. `0` means passed, non-zero means something to look at.

## Prerequisites

- **JDK 25** — the module targets Java 25, and the wrapper scripts refuse to run on less
- **Maven 3.9+**
- A **deployed guidance stack** — every mode but two reads resources that have to exist
- **AWS credentials** with `cloudformation:DescribeStacks`, plus `logs:FilterLogEvents`,
  `bedrock-agentcore:*` reads and `bedrock:GetKnowledgeBase` for the checks that use them.
  `--setup-test-users` additionally needs `cognito-idp:AdminGetUser`, `AdminCreateUser` and
  `AdminSetUserPassword`

## Build

```bash
mvn -f client/pom.xml clean package     # from the repository root
```

That produces `client/target/client-1.0.0.jar`. The wrapper scripts glob `client/target/*.jar`
rather than naming it, so renaming the artifact does not strand them.

## Getting to a runnable state

A fresh deployment needs two setup steps, in this order, because the second reads what the first
wrote:

```bash
./scripts/setup-users.sh --password 'TestPassword123!'
```

which is these two modes:

| Step | Flag | What it does | Writes |
|---|---|---|---|
| 1 | `--setup-test-users` | Puts the roster of test customers in the deployed user pool and records their credentials | `scripts/test-users-config-<region>.json` |
| 2 | `--setup` | Harvests every deployed stack's outputs and pins the test user from step 1 | `scripts/test-config.json` |

**Step 1 is the only mode in the harness that writes to AWS.** Everything else reads. It creates
users and resets passwords, which is worth knowing before pointing it at a shared pool.

Redeployed the stack? `./scripts/setup-users.sh --config-only` refreshes the runtime ARNs and
Cognito ids from the current outputs while keeping the users — the password is the one thing in
that file AWS cannot be asked for again.

## The default mode: scenario harness

No flag. Signs a test customer in and invokes the deployed supervisor once per scenario,
streaming each answer to the terminal as it arrives.

```bash
./scripts/check-supervisor.sh                            # every scenario, first customer
./scripts/check-supervisor.sh --agent order              # one scenario
./scripts/check-supervisor.sh --agent all --customer all # the whole roster
```

or directly:

```bash
java -jar client/target/client-1.0.0.jar --agent=browser --customer=0
```

The scenarios are the `AgentScenario` enum:

| Key | Prompt |
|---|---|
| `personalization` | "Give me some personalized product recommendations?" |
| `order` | "What is the status of my recent orders?" |
| `product` | "Can you recommend some products for me?" |
| `troubleshooting` | "What is the status of my recent orders?" |
| `browser` | Open `https://aws.amazon.com/bedrock/agentcore/` and describe it |
| `multi` | An order question and a recommendation request in one prompt |

Options: `--agent=` (a key or `all`, default all), `--customer=` (an index, a list `0,2,5`, or
`all`, default the first), `--config=` (the credentials file), `--log-dir=`.

Two things about this mode are deliberate and easy to misread as gaps:

- **A response at all is the pass condition.** The supervisor returns no tool metadata, so a
  scenario cannot check *which* sub-agent answered from the response alone. The delegation
  checks below establish that from the logs instead.
- **`troubleshooting` currently carries the order scenario's prompt.** Changing it changes which
  sub-agent the supervisor should reach for, so it belongs in a commit of its own rather than
  being fixed in passing.

`browser` is by some way the slowest — a managed browser session has to start and a page load
before there is anything to answer with — and the only one that writes more than a log: the
captured page arrives as a data URL frame and is decoded to a PNG beside the event log.

## The checks

Every check reads `scripts/test-config.json` and works **in the region that file records**. The
region is never a flag: checking resources somewhere other than where they were harvested would
be checking a different deployment. All of them accept `--test-config=` and `--profile=`.

### Infrastructure — `./scripts/check-infrastructure.sh`

Read-only, no model round trips, fast.

| Flag | Asks |
|---|---|
| `--verify-stacks` | The CloudFormation stacks deployed |
| `--verify-runtimes` | The AgentCore runtimes are ready to invoke |
| `--verify-gateways` | The Gateways and their targets exist |
| `--verify-knowledge-bases` | Both Knowledge Bases are `ACTIVE` |
| `--verify-memory` | AgentCore Memory is `ACTIVE` |
| `--verify-cognito` | The user pool and app client are as expected |

### Sub-agents — `./scripts/check-subagents.sh`

Each finds the agent's runtime, signs the customer in, invokes it, and reads its logs back. A
model round trip and ten to twenty seconds of CloudWatch propagation apiece.

`--verify-order-management`, `--verify-personalization`, `--verify-product-recommendation`,
`--verify-troubleshooting`, `--verify-browser`

### Supervisor and delegation — `./scripts/check-supervisor-delegation.sh`

| Flag | Asks |
|---|---|
| `--verify-supervisor-basic` | Does the supervisor answer at all? |
| `--verify-delegation-order` | An order query reached Order Management |
| `--verify-delegation-personalization` | A history question reached Personalization |
| `--verify-delegation-product` | A recommendation request reached Product |
| `--verify-delegation-troubleshooting` | A help request reached Troubleshooting |
| `--verify-delegation-browser` | A web address reached Browser |

**Run `--verify-supervisor-basic` first.** It is the cheapest — one model round trip, no waiting
for CloudWatch and no permission to read it. If it fails, all five delegation checks will fail
for the same reason and there is little point running them.

## Diagnostic and utility modes

`./scripts/check-utils.sh` and `./scripts/show-agent-logs.sh` cover most of these.

**`--verify-config`** — the only mode that talks to nothing: no AWS call, no credentials, no
region. It finds `test-config.json` and names the required fields that are absent. The cheapest
first step when another check complains about its configuration, and the right one after copying
a configuration between machines. Left to itself it also searches the older
`deployment_validation/` location, so a deployment validated before the files moved still reads.

**`--verify-structure`** — holds the harness up against itself. A renamed method cannot survive
`mvn compile`; what the compiler cannot see is that every mode is declared *twice* — as a
`ModeRunner` bean claiming a flag, and in `MODE_OPTIONS` so the scenario harness stands aside for
it. Each way of disagreeing fails silently: a mode missing from `MODE_OPTIONS` runs *alongside*
the scenario harness, and a registered flag no mode claims silences everything and exits 0. This
is the check that catches both. It has no wrapper script; run it straight from the jar.

**`--describe-resources`** — prints what AWS says about every deployed resource, unjudged: a
status printed rather than compared against a list, and every output a stack publishes rather
than only the harvested ones. Reach for it when a check reports something missing and the next
question is whether the resource is absent or merely named differently.

**`--show-agent-logs`** — reconstructs one agent's conversation from its log group: what it
reasoned, which tools it called with which arguments, what came back, and which long-term
memories Memory had handed it. Takes `--agent=` (`supervisor`, `personalization`,
`order-management`, `product-recommendation`, `troubleshooting`), `--minutes=` (default 30) and
`--log-dir=`. It invokes nothing, so it shows what the last run left behind — run a scenario
first if the window comes back empty.

**`--verify-context-propagation`** — asks the supervisor something that makes it delegate, then
reads the **sub-agent's** logs. The delegation checks read the supervisor's logs and see a tool
being called; this checks the hop beyond that — whether the customer, the session and an
authenticated request actually arrived. A supervisor that delegates while dropping the caller's
identity passes those and fails this, and since sub-agents resolve who is asking from the token
rather than the query, that is the difference between an answer about this customer's orders and
an answer about nobody's. Takes `--agent=`.

**`--verify-authentication`** — signs the test customer in through Cognito's *administrator*
flow, answering the first-login challenge if the pool raises one. Note this is not how the rest
of the harness signs in: everything else uses the app client alone (`USER_PASSWORD_AUTH`) and
needs no pool administrator, whereas this needs `cognito-idp:AdminInitiateAuth`. Read a failure
here as a possible missing permission before reading it as a broken deployment. `--create-test-user`
lets it create the user first; off by default, because it writes to the pool.

## Where files go

Every default path is resolved against the **repository root**, not the working directory —
`RepositoryRoot` walks up looking for `scripts/`, from the working directory first and the
running jar second. So a run from `client/`, from the root, or from outside the checkout
entirely all read and write the same files. A path given explicitly on the command line stays
relative to the working directory, since that is what someone typing one means.

| Path | Written by | Read by |
|---|---|---|
| `scripts/test-users-config-<region>.json` | `--setup-test-users` | the scenario harness |
| `scripts/test-config.json` | `--setup` | every check |
| `logs/streaming_events_<timestamp>.log` | the scenario harness, one per invocation | you |
| `logs/*.png` | the browser scenario | you |

## Tests

```bash
mvn -f client/pom.xml test
```

58 test classes, no AWS involved. The seam that makes that possible is
`InvocationEventListener`: parsing is kept behind an interface rather than printing directly, so
the parser — the one component here with real logic — is tested without capturing stdout, and
the console reporter, the log writer and the screenshot writer are just three listeners composed
together at the call site.

## Things worth knowing before changing something

- **The `ObjectMapper` bean is declared, not autoconfigured.** Spring Boot 4.1 autoconfigures a
  *Jackson 3* mapper (`tools.jackson.databind`), and this module is written against Jackson 2,
  which is on the classpath because the AWS SDK depends on it. They are unrelated types, so the
  autoconfigured bean cannot satisfy these injection points. See `TestClientConfiguration`.
- **`spring-boot-starter-web` is deliberately absent** and `web-application-type: none` is set.
  Without it Boot starts Tomcat and hangs after the run finishes.
- **The `signin` SDK module is a dependency nothing references.** It is what lets the default
  credentials chain resolve a profile using `login_session`, which it otherwise skips with "the
  'signin' service module must be on the class path".
- **The response body is parsed inside the exchange.** `AgentInvoker` uses `exchange` rather than
  `retrieve` so frames are read as a stream while the connection is open — that is what makes
  the answer appear as it is written rather than all at once.
- **Read timeout is 120s.** The supervisor fans out to sub-agents, each with a model round trip.
- **Adding a mode means touching two places.** Register the flag in `MODE_OPTIONS` as well as
  implementing `ModeRunner`, then run `--verify-structure`, which exists precisely because
  nothing else catches forgetting one.
