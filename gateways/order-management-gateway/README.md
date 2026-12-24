# Order Management Gateway

The two Lambda targets behind the AgentCore Gateway the
[Order Management Agent](../../agents/order-management-agent/README.md) calls, and the tool schemas
that publish them as MCP tools.

**The gateway itself is not declared here.** It is an AgentCore resource created by
`OrderManagementAgentStack` through the shared gateway custom resource, together with the Cedar
policy engine attached to it. This directory holds only what the gateway points at: two Java
functions and the JSON that describes them to a model.

```mermaid
flowchart LR
    AGENT["Order Management Agent<br/>one MCP session per invocation"]

    subgraph GW["AgentCore Gateway · order-management-gateway"]
        MCP["MCP streamable HTTP<br/>Cognito JWT inbound"]
        CEDAR{{"AgentCore Policy · Cedar<br/>ENFORCE"}}
        MCP --> CEDAR
    end

    subgraph THIS["this directory"]
        direction TB
        subgraph T1["target: orders"]
            OS["orders-tools.json"]
            OH["OrdersHandler<br/>OrderRepository · 10 rows"]
        end
        subgraph T2["target: inventory"]
            IS["inventory-tools.json"]
            IH["InventoryHandler<br/>InventoryRepository · 15 rows"]
        end
    end

    AGENT -->|"tools/call"| MCP
    CEDAR -->|"get_orders<br/>get_orders_summary"| OH
    CEDAR -->|"get_inventory<br/>get_inventory_summary"| IH
    CEDAR -.->|"forbid: product_name ~ 'apple watch'"| X(["denied, no Lambda invoked"])

    OS -.->|"read at synth by CDK,<br/>published as the target's tools"| MCP
    IS -.-> MCP

    OH -->|"{ statusCode, body: '{data, count}' }"| CEDAR
    IH --> CEDAR
```

## One tool call, end to end

```mermaid
sequenceDiagram
    autonumber
    participant A as Agent
    participant G as Gateway
    participant C as Cedar policy engine
    participant L as OrdersHandler / InventoryHandler
    participant R as Repository

    A->>G: tools/call get_inventory { product_name: "smartwatch" }
    G->>C: authorize · arguments arrive as context.input
    C-->>G: permit (baseline) unless a forbid matches
    G->>L: invoke · arguments as the event, tool name in client context
    L->>L: toolName(context) → strip "inventory___" prefix
    L->>L: InventoryFilters.fromParameters(event + queryStringParameters)
    L->>R: query(filters)
    R-->>L: matching rows
    L-->>G: { statusCode: 200, body: "{\"data\":[…],\"count\":2}" }
    G-->>A: tool result
```

Two things are load-bearing and easy to miss:

**The tool name is not in the event.** Arguments sit at the root of the payload, so a target
serving more than one tool cannot tell them apart from the event alone. The gateway passes the
name in the Lambda *client context* under `bedrockAgentCoreToolName`, prefixed with the target
name — `orders___get_orders`. `toolName(Context)` strips everything up to the last `___`. Absent a
client context (a direct `aws lambda invoke`, a test) the handler falls back to matching `path`
against `/orders/summary` or `/inventory/summary`, which is what keeps the functions invokable by
hand.

**Failures come back as a 200-shaped 500, never as a throw.** The caller is a model deciding what
to say next, so every exception is caught and rendered as `{ "statusCode": 500, "body":
"{\"error\":…}" }`. A thrown exception would reach the model as a gateway-level error with nothing
in it worth reading.

## The tools

| Tool | Arguments | Returns |
| --- | --- | --- |
| `get_orders` | `customer_id`, `order_id`, `order_status`, `shipping_status`, `return_status`, `limit` | `{ data: [Order], count }` |
| `get_orders_summary` | — | `{ data: [{ order_status, total_orders }], count }`, most populated status first |
| `get_inventory` | `product_id`, `product_name`, `category`, `in_stock`, `low_stock`, `limit` | `{ data: [InventoryItem], count }` |
| `get_inventory_summary` | — | `{ data: [{ category, total_items, in_stock_items }], count }`, largest category first |

Filters are AND-ed, and every one is optional — `get_orders` with no arguments returns all ten
orders. Matching is exact and case-sensitive on everything except `product_name`, which is a
lowercased substring match.

`data` is always a JSON *string* in `body`, because that is the envelope the gateway expects; the
`data`/`count` pair inside it is this project's convention for the row-returning tools — these two
and the product-recommendation pair — not something AgentCore imposes.

### The schemas are the contract

`schemas/orders-tools.json` and `schemas/inventory-tools.json` are read at synth time by
`OrderManagementAgentStack` (`Json.readFile`) and handed to the gateway as the target's tool
schema. They are the only description of these tools the model ever sees — there is no annotation
on the Java side that generates them, and nothing checks that they agree with the handler.

So the snake_case property names in the schema, the `@JsonProperty` names on `Order` and
`InventoryItem`, and the keys `OrderFilters`/`InventoryFilters` read all have to be kept in step by
hand. Editing a schema is a redeploy of the stack, not of the Lambda.

### The data

Static in-memory demo data — ten orders, fifteen inventory items — so there is no database to
provision and a tool call is pure compute. Five customers (`cust001`–`cust005`), five product
categories (`headphones`, `watch`, `speaker`, `computer`, `phone`).

`p015 apple watch` is in the inventory on purpose: it is the row the Cedar `forbid` in the stack
exists to keep unreachable. The data has to contain it for the policy to be demonstrating anything
— remove it and the block still passes, having stopped a query that would have returned nothing.

## Two ways this gets deployed

`ToolLambda` in the CDK app picks one, from the same `-c nativeImage=true` flag that switches the
agents' images:

| | Default | `nativeImage=true` |
| --- | --- | --- |
| Package | Shaded jar (`orders-lambda.jar`) | Container image, GraalVM binary |
| Runtime | Managed Java 25 | Custom runtime (`provided.al2023`), ARM64 |
| Entry point | `OrdersHandler::handleRequest` | `src/native/java/NativeMain`, compiled in |
| Built by | Maven in the SAM build image | [`gateways/Dockerfile.native`](../Dockerfile.native) |
| Cold start | JVM start | ~10 ms |

A native Lambda *is* its own runtime, so the binary carries the invocation loop itself — that comes
from [`gateways/shared/lambda-native-runtime`](../shared/lambda-native-runtime), declared as an
ordinary dependency inside each module's `native` profile and reachable only from `src/native/java`,
a source root only that profile adds. The default build never compiles it and never needs the
module on its classpath, which is what keeps the jar `cdk deploy` produces exactly what it was.

CloudFormation switches a live function's packaging in place, so flipping the flag keeps the
function's name, its role, and the gateway target pointing at it.

### Why each module has a parent-less pom

Both `pom.xml` files are standalone and duplicate their configuration on purpose. Every module is
built twice: in the repo-root reactor, and again in isolation at deploy time, where the *module
directory* is the build context and nothing above it exists. A module inheriting from the root pom
would build fine under `mvn package` and fail under `cdk deploy`.

## Building and testing

```bash
mvn -pl gateways/order-management-gateway/lambdas/orders,gateways/order-management-gateway/lambdas/inventory test   # from the repo root
mvn test                                                       # or from either module directory
mvn -Pnative native:compile                                    # needs GraalVM; produces target/bootstrap
```

Unit tests exercise the handlers through their real repositories — no AWS calls, no mocks beyond a
`TestContext` that carries a tool name. They cover each filter, the summary grouping and ordering,
the legacy query-string payload, and that a failure is reported as a 500 rather than thrown.

Deployed by `OrderManagementAgentStack` as part of `./scripts/deploy-infrastructure.sh`. Verified end to end
against the live gateway with:

```bash
./scripts/check-subagents.sh --verify-order-management   # agent answers, and reached these tools
java -jar client/target/client-1.0.0.jar --verify-gateways   # gateway ACTIVE with both targets
```

## Things worth knowing

**The schema's `limit` cap is documentation, not enforcement.** Both schemas say "default 50, max
100", and the default is real — an absent or blank `limit` becomes `DEFAULT_LIMIT` (50). The cap is
not: `OrderFilters.integer` parses whatever arrives and passes it straight to `Stream.limit`.
Harmless against ten rows; something to fix before either repository is backed by anything real. A
*negative* limit means unlimited, which is how the tests ask for every row.

**Cedar cannot fold case, and this is the layer that can.** The policy in the stack enumerates four
spellings of "apple watch" because Cedar's `like` takes only `*` and the language has no lowercasing
function. `InventoryRepository` lowercases both sides before matching, so `APple watch` passes the
policy and then matches here. The policy is the only place casing is reasoned about — nothing
downstream re-checks.

**The `forbid` only bites on `product_name`.** It guards with `context.input has "product_name"`,
and only `get_inventory` declares that argument. `get_orders` and both summary tools carry no
product name, so the condition is false for them rather than an evaluation error — a customer can
still reach an apple watch order through `get_orders`, which returns `product_name` in its rows
without accepting it as a filter.

**Removing the baseline `permit` breaks everything, not one thing.** Cedar is default-deny and the
engine authorizes every tool call, so the `ALLOW_CUSTOMERS_POLICY` in the stack is what keeps the
gateway serving at all. It is marked DO NOT REMOVE there for that reason.

**`in_stock` is a boolean in, a string out.** The tool argument is a JSON boolean; the stored column
is `"yes"`/`"no"`, and `InventoryFilters` translates. `low_stock` is derived (`quantity <=
reorder_threshold`), not stored.

**Gateway logs need their own delivery.** `ObservabilityDelivery.forGateway` in the stack is what
puts the gateway hop into CloudWatch. Without it a trace jumps from the agent straight to the tool
result, and a Cedar denial or a slow Lambda has nothing explaining it.
