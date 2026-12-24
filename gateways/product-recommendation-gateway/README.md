# Product Recommendation Gateway

The two Lambda targets behind the AgentCore Gateways the
[Product Recommendation Agent](../../agents/product-recommendation-agent/README.md) calls, and the
tool schemas that publish them as MCP tools.

**The gateways are not declared here.** They are AgentCore resources created by
`ProductRecommendationAgentStack` through the shared gateway custom resource. This directory holds
only what they point at: two Java functions and the JSON that describes them to a model.

**And there are two of them.** Its siblings — [order-management](../order-management-gateway/README.md)
and [personalization](../personalization-gateway/README.md) — each put two targets behind *one*
gateway. Here the split goes one level higher: `sponsored-products-gw` and `organic-products-gw` are
separate gateways with one target apiece, so paid placements and data-driven picks stay
independently deployable. The directory name is singular; the deployed shape is not.

The agent pays for that split by opening two MCP sessions per invocation instead of one, and by
needing both — its whole job is blending the two catalogues, and a session holding only half of them
would let the model quietly recommend sponsored products alone.

```mermaid
flowchart LR
    AGENT["Product Recommendation Agent<br/>two MCP sessions per invocation"]

    subgraph GW1["AgentCore Gateway · sponsored-products-gw"]
        MCP1["MCP streamable HTTP<br/>Cognito JWT inbound"]
    end

    subgraph GW2["AgentCore Gateway · organic-products-gw"]
        MCP2["MCP streamable HTTP<br/>Cognito JWT inbound"]
    end

    subgraph THIS["this directory"]
        direction TB
        subgraph T1["target: sponsored-products"]
            SS["sponsored-products-tools.json"]
            SH["SponsoredProductsHandler<br/>SponsoredProductRepository · 20 rows"]
        end
        subgraph T2["target: organic-products"]
            OS["organic-products-tools.json"]
            OH["OrganicProductsHandler<br/>OrganicProductRepository · 25 rows"]
        end
    end

    AGENT -->|"tools/call"| MCP1
    AGENT -->|"tools/call"| MCP2

    MCP1 -->|"get_top_rated_sponsored<br/>get_highest_priority_sponsored<br/>get_sponsored_by_tier"| SH
    MCP2 -->|"get_top_rated_organic<br/>get_best_sellers<br/>get_most_popular"| OH

    SS -.->|"read at synth by CDK,<br/>published as the target's tools"| MCP1
    OS -.-> MCP2

    SH -->|"{ statusCode, body: '{data, count}' }"| MCP1
    OH --> MCP2
```

**There is no Cedar policy engine on either gateway.** `order-management-gateway` attaches one;
these two do not, so every tool call that clears the gateway's Cognito JWT check reaches a Lambda.
Nothing in this directory is customer-scoped, which is why that is defensible here — see
[Things worth knowing](#things-worth-knowing).

## One tool call, end to end

```mermaid
sequenceDiagram
    autonumber
    participant A as Agent
    participant G as organic-products-gw
    participant L as OrganicProductsHandler
    participant R as OrganicProductRepository

    A->>G: tools/call get_most_popular { category: "laptop", limit: 5 }
    G->>L: invoke · arguments as the event, tool name in client context
    L->>L: toolName(context) → strip "organic-products___" prefix
    L->>L: OrganicProductFilters.fromParameters(event)<br/>limit capped at MAX_LIMIT (50)
    L->>R: mostPopular(filters)
    R->>R: filter category · drop out-of-stock · sort by popularity_score · limit
    R-->>L: matching rows
    L-->>G: { statusCode: 200, body: "{\"data\":[…],\"count\":5}" }
    G-->>A: tool result
```

Three things are load-bearing and easy to miss:

**The tool name is not in the event.** Arguments sit at the root of the payload, and each of these
targets serves three tools, so neither handler can tell them apart from the event alone. The gateway
passes the name in the Lambda *client context* under `bedrockAgentCoreToolName`, prefixed with the
target name — `organic-products___get_most_popular`. Both handlers strip everything up to the last
`___`.

**Absent that client context, these handlers return 400 rather than guessing.** This is where they
side with the personalization pair and part company with the order-management pair, which falls back
to matching `path` and so stays invokable by a bare `aws lambda invoke`. Here a direct invoke has to
supply the client context itself, or it gets `No tool name provided in context` back.

**Failures come back as a 200-shaped 500, never as a throw.** The caller is a model deciding what to
say next, so every exception is caught and rendered as `{ "statusCode": 500, "body":
"{\"error\":…}" }`. A thrown exception would reach the model as a gateway-level error with nothing in
it worth reading.

## The tools

Sponsored, on `sponsored-products-gw`:

| Tool | Arguments | Returns |
| --- | --- | --- |
| `get_top_rated_sponsored` | `category`, `limit` | `{ data: [SponsoredProduct], count }`, best rated first, ties broken on review count |
| `get_highest_priority_sponsored` | `category`, `limit` | `{ data, count }`, lowest `priority` first (1 is the best placement), ties broken on rating |
| `get_sponsored_by_tier` | `sponsor_tier` (**required**), `limit` | `{ data, count }`, one tier only, ordered by priority |

Organic, on `organic-products-gw`:

| Tool | Arguments | Returns |
| --- | --- | --- |
| `get_top_rated_organic` | `category`, `limit`, `include_out_of_stock` | `{ data: [OrganicProduct], count }`, best rated first, ties broken on review count |
| `get_best_sellers` | `category`, `limit`, `include_out_of_stock` | `{ data, count }`, most `units_sold` first, ties broken on rating |
| `get_most_popular` | `category`, `limit`, `include_out_of_stock` | `{ data, count }`, highest blended `popularity_score` first |

All six are the same query over the same catalogue with a different `ORDER BY` — the schemas say so
outright, so a model that has called one knows not to expect new rows from another. Every argument
is optional except `sponsor_tier`. `limit` defaults to 10 and is capped at 50; `category` matching is
exact and case-sensitive on both sides.

`data` is always a JSON *string* in `body`, because that is the envelope the gateway expects; the
`data`/`count` pair inside it is this project's convention for the row-returning tools — these six
and the order-management pair — not something AgentCore imposes.

### The schemas are the contract

`lambdas/sponsored-products/src/main/resources/schemas/sponsored-products-tools.json` and
`lambdas/organic-products/src/main/resources/schemas/organic-products-tools.json` are read at synth
time by `ProductRecommendationAgentStack` (`Json.readFile`) and handed to each gateway as its
target's tool schema. They are the only description of these tools the model ever sees — there is no
annotation on the Java side that generates them, and nothing checks that they agree with the handler.

So the snake_case property names in the schema, the `@JsonProperty` names on `SponsoredProduct` and
`OrganicProduct`, and the keys `SponsoredProductFilters`/`OrganicProductFilters` read all have to be
kept in step by hand. Editing a schema is a redeploy of the stack, not of the Lambda.

Note where they live. The siblings keep their schemas in a `schemas/` directory at the gateway root;
these two sit inside each module's `src/main/resources`, which is what a module built in isolation
can see.

### The data

Static in-memory demo data, so there is no database to provision and a tool call is pure compute.
Both catalogues span the same five categories — `smartphone`, `laptop`, `smartwatch`, `speaker`,
`headphones`.

**Sponsored** is twenty rows, four per category, each carrying a `sponsor_company`, a `priority` and
a `sponsor_tier` (`platinum`/`gold`/`silver`/`bronze`, one of each per category). There is no stock
on a sponsored row: a paid placement is always sellable.

**Organic** is twenty-five rows, five per category, carrying `units_sold`, `stock_quantity` and a
derived `popularity_score`. One row per category is out of stock — always the lowest-rated of the
five — so the default `include_out_of_stock: false` leaves twenty rows visible, and the catalogues
look the same size until you ask for the rest.

`popularity_score` is computed in `OrganicProduct.of` rather than stored:

```
rating * 0.3  +  ln(review_count + 1) * 0.3  +  ln(units_sold + 1) * 0.4
```

## Two ways this gets deployed

`ToolLambda` in the CDK app picks one, from the same `-c nativeImage=true` flag that switches the
agents' images:

| | Default | `nativeImage=true` |
| --- | --- | --- |
| Package | Shaded jar (`sponsored-products-lambda.jar`, `organic-products-lambda.jar`) | Container image, GraalVM binary |
| Runtime | Managed Java 25 | Custom runtime (`provided.al2023`), ARM64 |
| Entry point | `SponsoredProductsHandler::handleRequest` / `OrganicProductsHandler::handleRequest` | `src/native/java/NativeMain`, compiled in |
| Built by | Maven in the SAM build image | [`gateways/Dockerfile.native`](../Dockerfile.native) |
| Cold start | JVM start | ~10 ms |

A native Lambda *is* its own runtime, so the binary carries the invocation loop itself — that comes
from [`gateways/shared/lambda-native-runtime`](../shared/lambda-native-runtime), declared as an
ordinary dependency inside each module's `native` profile and reachable only from `src/native/java`,
a source root only that profile adds. The default build never compiles it and never needs the module
on its classpath, which is what keeps the jar `cdk deploy` produces exactly what it was.

CloudFormation switches a live function's packaging in place, so flipping the flag keeps the
function's name, its role, and the gateway target pointing at it.

Both functions get 512 MB and a 30-second timeout, because a tool call happens inside an agent turn a
customer is waiting on. Neither gets any AWS permission beyond CloudWatch logging — there is nothing
below them to call.

### Why each module has a parent-less pom

Both `pom.xml` files are standalone and duplicate their configuration on purpose. Every module is
built twice: in the repo-root reactor, and again in isolation at deploy time, where the *module
directory* is the build context and nothing above it exists. A module inheriting from the root pom
would build fine under `mvn package` and fail under `cdk deploy`.

## Building and testing

```bash
mvn -pl gateways/product-recommendation-gateway/lambdas/sponsored-products,gateways/product-recommendation-gateway/lambdas/organic-products test   # from the repo root
mvn test                                                       # or from either module directory
mvn -Pnative native:compile                                    # needs GraalVM; produces target/bootstrap
```

Twenty-seven unit tests — thirteen sponsored, fourteen organic — with no AWS calls and no mocks
beyond a `TestContext` that carries a tool name. They pin each sort order against real product ids
(so a change to the catalogue that reorders a result fails here rather than in a conversation), the
`popularity_score` arithmetic to four decimal places, the default and the cap on `limit`, `limit`
arriving as either a number or a string, the out-of-stock exclusion, the `sponsor_tier` requirement,
that `get_sponsored_by_tier` ignores a `category` it was passed anyway, and that a failure is
reported as a 500 rather than thrown.

Deployed by `ProductRecommendationAgentStack` as part of `./scripts/deploy-infrastructure.sh`.
Verified end to end against the live gateways with:

```bash
./scripts/check-subagents.sh --verify-product-recommendation   # agent answers, and reached these tools
java -jar client/target/client-1.0.0.jar --verify-gateways     # both gateways ACTIVE with their target
```

## Things worth knowing

**Nothing here is customer-scoped, and that is why there is no Cedar policy.** Neither handler takes
a `customer_id`, reads the caller's JWT, or returns anything that differs by who asked — a product
catalogue is the same catalogue for everyone. The gateway's Cognito check is doing the whole job of
deciding *whether* a caller may see the catalogue, and there is no second question about *which*
rows. Worth keeping in mind before per-customer pricing or stock is added: the layer that would
enforce it does not exist on these two gateways.

**Five products exist in both catalogues, and they are exactly the platinum tier.** `Nova 5G
Smartphone`, `ProMax Laptop`, `VitaFit Smartwatch`, `SonicWave Bluetooth Speaker` and `ZenSound
Wireless Headphones` appear on both sides at the same price and the same rating, under different ids
(`sp001`/`op001` and so on) and with different review counts. That is the point — it is what lets the
agent demonstrate a sponsored placement for a product that also earns its way in organically — but a
blended answer can list the same product twice, and nothing below the model deduplicates.

**A negative `limit` bypasses the cap entirely.** `Math.min(limit, MAX_LIMIT)` leaves `-1` as `-1`,
and the repositories read any negative limit as unlimited. The schemas say "range 1-50", which is
documentation and not enforcement — the model is one `limit: -1` away from the whole catalogue.
Harmless against twenty-five rows; something to fix before either repository is backed by anything
real.

**A non-numeric `limit` is a 500, not a 400.** `Integer.parseInt` on `"ten"` throws
`NumberFormatException`, which the catch-all renders as `Unexpected error: For input string: "ten"`.
The model sees a server failure for what is really a bad argument, and no other malformed argument
behaves this way — `category` and `sponsor_tier` are read as strings and simply match nothing.

**`get_most_popular` is a sales ranking wearing a blend.** Every organic product is rated between 4.0
and 4.9, so the rating term spans 0.27 of the score, while `ln(units_sold)` spans nearly three times
that. Called with no category it returns four headphones, four speakers, one smartwatch and one
smartphone — the cheap high-volume end of the catalogue — and never a laptop, whose best row
(`op006 ProMax Laptop`, tied for the highest rating in the catalogue at 4.9) sits outside the default
top ten. The schema recommends this tool "for balanced recommendations when you don't have a specific
sorting preference"; balanced is not what the weighting produces on this data.

**`sponsor_tier` is required in two places, and neither is the gateway.** The schema marks it
`required`, and `SponsoredProductsHandler` checks it again before dispatching, returning
`sponsor_tier parameter is required for get_sponsored_by_tier` as a 400. The gateway itself does not
validate arguments against the schema, so the handler's check is the one that actually fires — and
without it the tier filter would match on `null` and return an empty list that reads to a model like
a tier with nothing in it.

**`get_sponsored_by_tier` silently ignores `category`.** The filter record parses `category` for
every tool, but `byTier` queries on tier alone. A model that has been filtering by category and then
switches to this tool gets the whole tier across all five categories back, with no indication its
argument was dropped. The schema does not declare `category` for this tool, which is the only thing
discouraging it.

**Category matching is exact and case-sensitive on both sides.** `smartphone` matches; `Smartphone`
returns zero rows and a `count` of 0, which is indistinguishable from a category that is genuinely
empty. Both schemas enumerate the five valid values in the argument description, and that enumeration
is the only defence.

**`include_out_of_stock` has no counterpart on the sponsored side.** Sponsored rows carry no stock
field at all, so a blended answer mixes rows that were filtered for availability with rows that were
never checked. Both handlers are right about their own data; the inconsistency only appears once the
model puts the two lists side by side.

**Gateway logs need their own delivery.** `ObservabilityDelivery.forGateway` in the stack is called
twice, once per gateway, under `product-recommendation-sponsored-gateway` and
`product-recommendation-organic-gateway`. Without it a trace jumps from the agent straight to the
tool result, with nothing explaining a slow hop in between — and with two gateways there are two
places for that to happen.
