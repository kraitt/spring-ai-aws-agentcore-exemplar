# Scripts

Everything that deploys, prepares, checks, inspects and tears down a running copy of the
Customer Support Assistant.

Only two of these scripts do work themselves. `deploy-infrastructure.sh` drives Maven and the
CDK CLI; `cleanup-infrastructure.sh` drives `cdk destroy` and deletes local files. The other
six are thin front ends over the Spring Boot test client in `client/` — they find its jar,
check the prerequisites a mode needs before a JVM starts, run one JVM per check, and summarise
the results. The judgement all lives in the Java; these scripts exist so that a failure names
the thing to do about it rather than a stack trace.

Every script accepts `-h` / `--help` and prints the same reference you will find below.

---

## The order things happen in

```bash
# 1. Deploy. Roughly 25-30 minutes cold on x86, 15-20 on ARM.
./scripts/deploy-infrastructure.sh --profile my-profile --region eu-west-1

# 2. Build the client the remaining scripts run.
mvn -f client/pom.xml package

# 3. Seed the test customers and harvest the deployed stacks into a config file.
./scripts/setup-users.sh --password 'TestPassword123!'

# 4. Check, cheapest first.
./scripts/check-infrastructure.sh          # is everything deployed and ACTIVE?
./scripts/check-subagents.sh               # does each specialized agent answer?
./scripts/check-supervisor-delegation.sh   # does the supervisor delegate to the right one?
./scripts/check-supervisor.sh              # does it answer a real customer, end to end?

# 5. When something failed, read what the agent was actually thinking.
./scripts/show-agent-logs.sh supervisor --minutes 60

# 6. When you are done.
./scripts/cleanup-infrastructure.sh
```

Steps 2 and 3 are the ones people skip. Without the jar every script but `deploy-` and
`cleanup-` stops immediately; without `test-config.json` every check stops immediately. Both
say so.

---

## Prerequisites

| | Needed by | Notes |
| --- | --- | --- |
| AWS credentials | all | An expired session is caught up front by `deploy-infrastructure.sh`; the checks surface it later, part-way through a run. |
| Java 25+ on `PATH` | all but `cleanup-` | The client is built for Java 25. |
| Maven | `deploy-`, and building the client | |
| Docker, 8 GB+ free | `deploy-` | Agent images are built for ARM64. `NATIVE_IMAGE=true` needs 8-16 GB. |
| CDK CLI, bootstrap v21+ | `deploy-`, `cleanup-` | The deploy script bootstraps or offers to upgrade. |
| `client/target/client-1.0.0.jar` | every check script | `mvn -f client/pom.xml package` |
| `scripts/test-config.json` | every check script, `show-agent-logs.sh` | Written by `setup-users.sh`. |

The check scripts locate the jar by extension rather than by artifact name (`client/target/*.jar`,
minus `-sources`/`-javadoc`), so renaming the artifact does not strand them.

All of them resolve the repository root from their own location and `cd` there before doing
anything, so it does not matter which directory you invoke them from. Paths you pass on the
command line stay relative to your working directory.

---

## Region and profile

There are two conventions here, and the difference is deliberate.

**`deploy-infrastructure.sh`, `cleanup-infrastructure.sh` and `setup-users.sh` take a region**,
because they are choosing where to put things — or, for cleanup, where to take them away from.
The deploy and cleanup scripts share one precedence, mirroring the AWS CLI's own, and both print
which source they used in the banner:

1. the region argument — `--region` for deploy, the second position for cleanup
2. `AWS_REGION`
3. `AWS_DEFAULT_REGION`
4. `aws configure get region` for the selected profile
5. `eu-west-1`

> The environment used to be skipped entirely, so `AWS_REGION=eu-west-1 ./deploy-infrastructure.sh`
> silently deployed wherever `aws configure get region` pointed. If you have a profile whose
> configured region differs from where you want the stacks, pass the region explicitly:
> `./scripts/deploy-infrastructure.sh --profile my-profile --region eu-west-1`.

**The check scripts and `show-agent-logs.sh` do not take a region.** They read the one
`test-config.json` records. Checking a region other than the one the resources were harvested
from would be checking a different deployment.

`--profile` is accepted everywhere except `check-supervisor.sh`, which signs in with the
profile recorded in the test users file instead. **`deploy-infrastructure.sh` is the one script
that insists on a profile**, from `--profile` or from `AWS_PROFILE` in the environment; the flag
wins when both are set. Everything else is a read, or a write to one pool, and falling back to
the AWS CLI's default profile is a recoverable mistake there. A deploy creates seven stacks'
worth of resources, so which account receives them is not left to whatever `~/.aws/config`
happens to name as default.

---

## Deployment

### `deploy-infrastructure.sh`

```
./scripts/deploy-infrastructure.sh [--profile PROFILE] [--region REGION] [--tag APPLICATION_TAG] [--model MODEL_ID]
```

| Flag | Default | Meaning |
| --- | --- | --- |
| `--profile` | `AWS_PROFILE` | AWS profile to deploy with. **Required** unless `AWS_PROFILE` is exported; the flag wins when both are given. Exported as `AWS_PROFILE` for the CDK CLI. |
| `--region` | see precedence above | Where the stacks land. |
| `--tag` | `spring-ai-aws-agentcore-exemplar` | Value of the `application` tag on every resource. |
| `--model` | `BEDROCK_SUPERVISOR_MODEL_ID` and `BEDROCK_AGENT_MODEL_ID`, then `eu.amazon.nova-pro-v1:0` | Bedrock model id or inference profile id for all six agents; overrides both variables. Pass it on every deploy, or the next one reverts. |

| Environment | Default | Meaning |
| --- | --- | --- |
| `AWS_PROFILE` | — | The profile used when `--profile` is absent. With neither, the script stops before the build rather than deploying into the CLI's default account. |
| `NATIVE_IMAGE` | `false` | `true` builds the six agents as GraalVM native images and the seven gateway tool Lambdas as native container images. Startup drops from ~1.7 s to ~0.1 s; the build takes 30-60 minutes and needs 8-16 GB free in Docker. |

Five steps:

1. **Build** — `mvn -B -q clean compile` in `cdk/`.
2. **Bootstrap** — bootstraps CDK if absent; if the bootstrap stack is older than version 21 it
   asks before upgrading, since that affects every CDK app in the account and region.
3. **Deploy** — one `cdk deploy --all`; CDK resolves the dependency order and parallelises.
4. **Verify outputs** — reads back every output the rest of the system needs and names each
   missing one individually rather than failing generically.
5. **Write `deployment-outputs.json`** — beside this script, whatever directory you ran it from.

It authenticates before it does anything else, so an expired session fails in two seconds with
an instruction rather than partway through a twenty-minute deploy.

**A failed first deploy can strand the stack in `ROLLBACK_FAILED`** — AgentCore Memory blocks
the rollback while it is still creating. Wait for the memory resource to reach `ACTIVE`, then
`aws cloudformation delete-stack` and redeploy.

### `cleanup-infrastructure.sh`

```
./scripts/cleanup-infrastructure.sh [PROFILE] [REGION]
```

| Argument | Default | Meaning |
| --- | --- | --- |
| `PROFILE` | AWS CLI default | AWS profile name. Also exported as `AWS_PROFILE`. |
| `REGION` | see precedence above | Which region's stacks and config file to remove. |

Interactive menu. It takes the same profile and region as `deploy-infrastructure.sh` and
resolves them the same way — positionally rather than as flags, and without deploy's insistence
on a profile — so whatever you deployed with tears down with the same values.

| Option | Removes |
| --- | --- |
| 1 | `test-users-config-*.json` and `test-config.json`. Cognito users are left alone. |
| 2 | `deployment-outputs.json`, `cdk/cdk.out/`, `cdk/target/`. |
| 3 | Both of the above. |
| 4 | The above plus every stack **except** `KnowledgeBaseStack` — keeps the ingested data, which is the slow part to rebuild. |
| 5 | The above plus every stack including the Knowledge Base. |
| 6 | Cancel. |

Options 4 and 5 confirm with a typed `yes` before destroying anything. Docker images are not
cleaned up; `docker system prune -a` reclaims that space, and affects every project on the
machine.

---

## Preparation

### `setup-users.sh`

```
./scripts/setup-users.sh --password PASSWORD [--profile PROFILE] [--region REGION]
./scripts/setup-users.sh --config-only     [--profile PROFILE] [--region REGION]
```

Runs two client modes in the order they depend on:

1. `--setup-test-users` creates the ten test customers in the deployed Cognito user pool and
   writes `scripts/test-users-config-REGION.json`.
2. `--setup` harvests every deployed stack output, pins the first test user from the file above,
   and writes `scripts/test-config.json`.

| Option | Meaning |
| --- | --- |
| `--password PASSWORD` | Password every test customer is left with. Must satisfy the pool policy: 8+ characters, mixed case, a number. May also be supplied as `TEST_USER_PASSWORD`. |
| `--config-only` | Rewrite the configuration from current stack outputs without touching the user pool. No password needed. |
| `--profile`, `--region` | As above. Region defaults to `AWS_REGION`, then `eu-west-1`. |

Step 1 writes to the user pool and needs `cognito-idp:AdminGetUser`, `AdminCreateUser` and
`AdminSetUserPassword`. Step 2 only reads. Both need `cloudformation:DescribeStacks`.
`--config-only` writes to neither.

Run `--config-only` after any redeploy: runtime ARNs and gateway ids change, and every check
reads them from this file.

---

## Checks

Four scripts, arranged by what they cost and what they prove. All are read-only apart from the
model invocations they make. Each runs one JVM per check so that one failure neither hides the
checks after it nor is hidden by them, prints a `PASS`/`FAIL` summary, and exits non-zero if
anything failed.

All four share the same two options:

| Option | Default | Meaning |
| --- | --- | --- |
| `--test-config PATH` | `scripts/test-config.json` | Harvested configuration to work from. |
| `--profile PROFILE` | AWS CLI default | AWS profile. |

Naming one or more check flags runs only those; naming none runs all of them.

### `check-infrastructure.sh` — is it all there?

Seconds, no model calls. The first thing to run and the first thing to reach for when
everything else fails the same way.

| Check | Asserts |
| --- | --- |
| `--verify-cognito` | User pool and app client exist |
| `--verify-gateways` | Gateways and their targets |
| `--verify-knowledge-bases` | Knowledge Bases are `ACTIVE` |
| `--verify-memory` | AgentCore Memory is `ACTIVE` |
| `--verify-runtimes` | Runtimes are ready to invoke |
| `--verify-stacks` | CloudFormation stacks deployed |

### `check-subagents.sh` — does each specialist answer?

A model round trip and 10-20 seconds of CloudWatch propagation per check. Each check finds the
agent's runtime, signs the test customer in, invokes it and reads its logs back.

`--verify-order-management`, `--verify-personalization`, `--verify-product-recommendation`,
`--verify-troubleshooting`, `--verify-browser`.

### `check-supervisor-delegation.sh` — does it hand off to the right one?

A model round trip apiece, plus fifteen seconds of log propagation for each of the five
delegation checks. These invoke the supervisor and then read the logs to establish which
sub-agent it handed the question to.

| Check | Asserts |
| --- | --- |
| `--verify-delegation-order` | An order query reaches Order Management |
| `--verify-delegation-personalization` | A history question reaches Personalization |
| `--verify-delegation-product` | A recommendation request reaches Product Recommendation |
| `--verify-delegation-troubleshooting` | A help request reaches Troubleshooting |
| `--verify-delegation-browser` | A web address reaches Browser |
| `--verify-supervisor-basic` | The supervisor answers at all |

`--verify-supervisor-basic` is the fastest way to establish that the supervisor is alive; run
it alone before spending twenty minutes on the rest.

A delegation check fails if its query falls outside the sub-agent's advertised tool scope — the
supervisor is then correctly refusing to delegate, and the query is what needs fixing, not the
routing.

### `check-supervisor.sh` — does it answer a real customer?

Runs the client's *default* mode, the scenario harness — no mode flag is what selects it. Signs
a test customer in and invokes the deployed supervisor once per scenario, streaming each
response back. It reads no logs and names no sub-agent; delegation is the other script's job.

| Option | Default | Meaning |
| --- | --- | --- |
| `--agent KEY` | `all` | `personalization`, `order`, `product`, `troubleshooting`, `browser`, `multi`, `all` |
| `--customer VALUE` | `0` | Index (`0`), list (`0,2,5`), or `all` |
| `--config PATH` | `scripts/test-users-config-REGION.json` | Credentials to sign in with |
| `--log-dir PATH` | `logs` at the repository root | Where per-invocation event logs are written |
| `--region REGION` | `AWS_REGION`, else `eu-west-1` | Used **only** to name the default credentials file |

There is no `--profile`: the credentials file names the profile, as `setup-users.sh` recorded
it. Expect a five-second pause between scenarios to stay under the throttles. `browser` is the
slow one — a managed browser session has to start and a page load — and the only one that
writes more than an event log: the captured page is decoded to a PNG in the log directory.

### `check-utils.sh` — the machinery underneath

The pieces the four check scripts are built from, each exercised on its own, so a failure up
there can be narrowed to the piece that broke.

| Mode | Does |
| --- | --- |
| `--verify-authentication` | Signs the test customer in through Cognito's administrator flow |
| `--describe-resources` | Prints what AWS says about every deployed resource, unjudged |
| `--verify-config` | Reports which required fields the configuration is missing |
| `--verify-context-propagation` | Checks the caller's context survives the hop to a sub-agent |

| Option | Meaning |
| --- | --- |
| `--agent NAME` | Which delegation `--verify-context-propagation` provokes: `order`, `personalization`, `product`, `troubleshooting` |
| `--create-test-user` | Lets `--verify-authentication` create the user first. Off by default — it writes to the deployed pool and needs `cognito-idp:AdminCreateUser`. |

`--verify-config` talks to nothing: no AWS call, no credentials, no region. It is the cheapest
thing to run when another check complains about its configuration. Left to itself it also
searches the older `deployment_validation` location, so the script passes `--test-config`
through to it only when you name one explicitly.

Two pieces have no flag of their own because every mode above already exercises them:
`LogEvidence`, which reads a runtime's logs back, and `RuntimeInvoker`, which invokes one.

---

## Inspection

### `show-agent-logs.sh`

```
./scripts/show-agent-logs.sh [AGENT] [--minutes N] [--log-dir PATH]
                             [--test-config PATH] [--profile PROFILE]
```

Reads one agent's CloudWatch log group and prints the conversation it finds there: what the
agent reasoned, which tools it called with which arguments, what came back, and which long-term
memories AgentCore Memory had handed it before it started. It judges none of it — which is
exactly what you want once a check has failed and the question is what the agent was thinking.

| Agent | |
| --- | --- |
| `supervisor` (default) | The whole conversation, delegations included |
| `personalization`, `order-management`, `product-recommendation`, `troubleshooting` | One leg of it |

| Option | Default |
| --- | --- |
| `--minutes N` | `30` |
| `--log-dir PATH` | `logs` at the repository root |
| `--test-config PATH` | `scripts/test-config.json` |
| `--profile PROFILE` | AWS CLI default |

This only reads CloudWatch — it invokes nothing, so it shows what the last run left behind
rather than provoking a new one. An empty window almost always means nothing has been asked
recently; run a scenario first, or widen `--minutes`.

The Browser agent is not covered here. Its log group follows the same convention —
`/aws/bedrock-agentcore/runtimes/<runtime-id>-DEFAULT`, where the id is the
`BrowserAgentRuntimeId` output of `BrowserAgentStack` — so read it with `aws logs tail`.

Runtime log groups carry heavy OTLP telemetry (roughly 67 events a minute at idle) and
CloudWatch pages oldest-first, so a raw `aws logs tail` over a wide window can spend its entire
budget on noise before reaching anything interesting. This mode filters it.

---

## Files in this folder

| File | Written by | Committed |
| --- | --- | --- |
| `deployment-outputs.json` | `deploy-infrastructure.sh` step 5 | No — gitignored |
| `test-config.json` | `setup-users.sh` step 2 | No — gitignored |
| `test-users-config-<region>.json` | `setup-users.sh` step 1 | No — gitignored |

Nothing here writes logs. Every run artefact — the per-invocation event logs, the archived
CloudWatch events and the screenshots — goes to `logs/` at the repository root, which is
what `--log-dir` defaults to. The event logs earlier runs left in `scripts/test_logs/` have been
moved there, and that folder is gone.

**`deployment-outputs.json`** — a timestamped record of the region, account and every stack
output, for reference. Nothing reads it back.

**`test-config.json`** — the file every check and `show-agent-logs.sh` reads: the region, the
six runtime ARNs, the five gateway ids, both Knowledge Base ids, the Cognito pool and client,
the memory id, and one pinned test user with their password. Regenerate it after every redeploy
with `./scripts/setup-users.sh --config-only`.

**`test-users-config-<region>.json`** — the region, the profile, the pool and client, the
supervisor runtime, and all ten test customers with their emails, customer ids and passwords.
This is the file `check-supervisor.sh` signs in with.

> Two of these hold real passwords in plaintext. Both are gitignored, along with the older
> `client/src/main/resources/test-users-config*.json` location, and it is worth keeping them
> that way. The client reads these copies directly, so changing a password needs no rebuild.

---

## When something goes wrong

| Symptom | Cause | Fix |
| --- | --- | --- |
| "the Spring Boot test client has not been built" | No jar in `client/target/` | `mvn -f client/pom.xml package` |
| "the harvested configuration was not found" | No `test-config.json` | `./scripts/setup-users.sh --config-only` |
| Every check fails identically | The deployment, not the checks | `./scripts/check-infrastructure.sh`, then `./scripts/check-utils.sh --describe-resources` |
| A check complains about its configuration | Stale or incomplete config | `./scripts/check-utils.sh --verify-config` — no AWS call, so it is instant |
| Stacks deployed to the wrong region | The profile's configured region won | Pass the region: `./scripts/deploy-infrastructure.sh --profile my-profile --region eu-west-1` |
| Checks 200 for a while, then fail around 70 s in at the CloudWatch step | Expired AWS session. Cognito-token invocations still succeed, so it surfaces late and reads like a timeout | Refresh credentials and re-run |
| `show-agent-logs.sh` returns an empty window | Nothing invoked recently | Run a scenario, or widen `--minutes` |
| Deploy stuck in `ROLLBACK_FAILED` | AgentCore Memory blocks rollback while creating | Wait for the memory resource to reach `ACTIVE`, `delete-stack`, redeploy |
| A new agent 400s with no useful error | AgentCore's request headers exceed Tomcat's 8 KB default | Every existing agent sets `server.max-http-request-header-size: 16KB` in its `application.yaml`; a new one needs the same. A logger pinned to `WARN` hides the cause. |

For anything deeper than this table, `show-agent-logs.sh` is the tool: it shows the reasoning,
the tool calls and the memories, which is usually enough to see why an agent did what it did.
