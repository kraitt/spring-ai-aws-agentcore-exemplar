# Knowledge Base Seed Data

Thirty-four files, no code, no build. This directory is the entire corpus behind both Bedrock
Knowledge Bases in the guidance — everything the personalization agent knows about what a customer
browsed, and everything the troubleshooting agent is allowed to say about fixing a product.

```
knowledge-base-data/browsing-history/  ──┐                      ┌─▶ PersonalizationKB-<env>
                                          ├─ BucketDeployment ──┤        (browsing-history/)
knowledge-base-data/faqs/              ──┘   at cdk deploy      └─▶ TroubleshootingKB-<env>
                                                                         (faqs/)
```

Nothing here is read at runtime by any module. `KnowledgeBaseStack` zips these two directories as a
CDK asset, uploads them to S3, and starts an ingestion job; from then on the agents see embeddings,
not files. **Editing a file changes nothing until it is re-ingested** — see
[Changing the data](#changing-the-data).

## Layout

| Path | Files | Lands in | Ingested by |
| --- | --- | --- | --- |
| [`browsing-history/`](browsing-history) | 16 × `custNNN.txt` + 16 × `.metadata.json` | `agentcore-personalization-data-<env>-<account>-<region>` under `browsing-history/` | `PersonalizationKB-<env>` |
| [`faqs/`](faqs) | `faq.txt`, `ts_guide.txt` | `agentcore-troubleshooting-data-<env>-<account>-<region>` under `faqs/` | `TroubleshootingKB-<env>` |

Both prefixes are declared as `inclusionPrefixes` on their data source, and both buckets are
KMS-encrypted with the key `KnowledgeBaseStack` creates. The directory names and the S3 key prefixes
are the same string on purpose — `BucketDeployment` sets `destinationKeyPrefix` to match, so a local
path maps one-to-one onto an S3 key.

## `browsing-history/` — one customer per file

Sixteen customers, `CUST001`–`CUST016`, each a short free-text log of what they looked at. The
corpus is deliberately tiny: every file is under 700 bytes, which matters more than it looks
([below](#things-worth-knowing)).

```
Customer ID: CUST001

- Date: 2024-11-12, Session Start: 13:25
  - Product Browsed: ProMax Laptop (prod003)
  - Category: Computers
  - Time Spent: 25 minutes
  - Actions: Compared RAM and storage options; downloaded PDF spec sheet on processor compatibility
  - Total Clicks: 12
  - Likes on Product Ads: Yes
```

There is no schema and nothing validates these files. In practice they hold two shapes:

| Fields | Files | Sessions each |
| --- | --- | --- |
| `Product Browsed`, `Category`, `Time Spent`, `Actions`, `Total Clicks`, `Likes on Product Ads` | `cust001`–`cust005` | 2 |
| The same without `Time Spent` | `cust006`–`cust016` | 1 |

Sessions run 2024-11-10 to 2024-11-14. `Category` is one of `Computers`, `Electronics`,
`Headphones`, `Mobile Phones`, `Speaker`, `Watch` — note that `Electronics` is used for
multi-category sessions, and that these are **not** the five preferred-category values
`CustomerRepository` uses for profiles (`computer`, `watch`, `headphones`, `speaker`, `phone`).

### The sidecar is what makes tenant scoping possible

Every `custNNN.txt` has a `custNNN.txt.metadata.json` beside it, and all sixteen are the same file
with one value changed:

```json
{
  "metadataAttributes": {
    "customer_id": {
      "value": { "type": "STRING", "stringValue": "CUST001" },
      "includeForEmbedding": true
    }
  }
}
```

Bedrock recognises the `<object-key>.metadata.json` naming convention, attaches the attribute to
every chunk from that document, and does not ingest the sidecar as a document of its own. That
attribute is the whole isolation mechanism: `BedrockBrowsingKnowledgeBase` sends a
`RetrievalFilter` of `customer_id = <id upper-cased>` on every `Retrieve`, so one customer's query
cannot return another's history.

Two details are easy to get wrong when adding a customer:

- **The value is upper-case.** `CUST007`, not `cust007`. The Lambda upper-cases the id it was
  handed before comparing, which only works because the stored value is upper-case; a lower-case
  sidecar silently matches nothing.
- **`includeForEmbedding: true`** puts the customer id into the embedded text as well as the
  filterable metadata. It is not required for filtering — filtering works off the attribute — and
  it costs a little semantic drift in return for making the id itself searchable.

### The roster

| File | Category | Products browsed | Profile in `CustomerRepository`? | Cognito test user? |
| --- | --- | --- | --- | --- |
| `cust001` | Computers, Electronics | ProMax Laptop; ZenSound Headphones + SonicWave Speaker | yes | mateo_jackson@example.com |
| `cust002` | Watch | VitaFit Smartwatch (×2) | yes | martha_rivera@example.com |
| `cust003` | Speaker | SonicWave Bluetooth Speaker (×2) | yes | carlos_salazar@example.com |
| `cust004` | Watch, Electronics | VitaFit Smartwatch; ZenSound + SonicWave | yes | richard_roe@example.com |
| `cust005` | Mobile Phones | Nova 5G Smartphone (×2) | yes | jane_doe@example.com |
| `cust006` | Headphones | SoundSphere Pro Headphones | yes | mary_major@example.com |
| `cust007` | Watch | TrackMaster Smartwatch | yes | diego_ramirez@example.com |
| `cust008` | Speaker | ThunderBolt Speaker | yes | saanvi_sarkar@example.com |
| `cust009` | Computers | UltraBook Pro Laptop | yes | jorge_souza@example.com |
| `cust010` | Mobile Phones | Infinity Ultra 5G | yes | shirley_rodriguez@example.com |
| `cust011` | Computers | FlexTab Convertible Laptop | **no** | **no** |
| `cust012` | Watch | VitaFit Smartwatch | **no** | **no** |
| `cust013` | Headphones | ZenSound Wireless Headphones | **no** | **no** |
| `cust014` | Computers | ProMax Laptop | **no** | **no** |
| `cust015` | Mobile Phones | Nova 5G Smartphone | **no** | **no** |
| `cust016` | Speaker | ThunderBolt Speaker | **no** | **no** |

`cust011`–`cust016` exist only here. They have no profile in the personalization gateway's
`CustomerRepository` and no user in the Cognito pool, so nothing can sign in as them — they are
reachable only by an agent that is handed the id directly.

## `faqs/` — two documents, fourteen products

| File | Shape | Size |
| --- | --- | --- |
| `ts_guide.txt` | 14 products, each with an issue id and three numbered problems, each with a one-line suggested solution | 186 lines |
| `faq.txt` | The same 14 products, each with three questions: warranty period, third-party accessories, user manual | 213 lines |

Records are separated by `---` and keyed by product name:

```
Product Name: ZenSound Wireless Headphones
Category: Headphones
Issue ID: HD001
Common Problems:
1. Bluetooth connection issues
   - Suggested Solution: Reset the Bluetooth connection on both devices and try reconnecting.
```

Issue ids encode the category and are unique per product: `HD001`–`HD002` (headphones),
`SW001`–`SW002` (watches), `SP001`–`SP002` (speakers), `PC001`–`PC004` (laptops),
`PH001`–`PH004` (phones).

**Neither file has a `.metadata.json` sidecar.** There is nothing to filter on, and no way to tell
a `faq.txt` chunk from a `ts_guide.txt` chunk at query time except by reading Bedrock's own
`x-amz-bedrock-kb-source-uri`. That is a deliberate contrast with the browsing history, not an
oversight — the troubleshooting corpus is public to every customer, so it needs no scoping.

## How it gets into a knowledge base

All of this is [`KnowledgeBaseStack`](../cdk/src/main/java/com/amazonaws/guidance/customersupport/KnowledgeBaseStack.java);
nothing in this directory configures anything.

```mermaid
flowchart LR
    F1["browsing-history/<br/>16 txt + 16 sidecars"]
    F2["faqs/<br/>faq.txt, ts_guide.txt"]
    B1["S3 · personalization-data<br/>browsing-history/"]
    B2["S3 · troubleshooting-data<br/>faqs/"]
    DS1["CfnDataSource<br/>inclusionPrefixes"]
    DS2["CfnDataSource<br/>inclusionPrefixes"]
    E["Titan Embed Text v2<br/>1024-dim"]
    V["S3 Vectors bucket<br/>personalization-index · troubleshooting-index<br/>cosine"]
    KB1["PersonalizationKB-env"]
    KB2["TroubleshootingKB-env"]
    L1["browsing-kb λ<br/>Retrieve + customer_id filter"]
    L2["kb-query λ<br/>Retrieve"]

    F1 -->|BucketDeployment| B1 --> DS1 --> KB1
    F2 -->|BucketDeployment| B2 --> DS2 --> KB2
    KB1 --> E
    KB2 --> E
    E --> V
    KB1 --> L1
    KB2 --> L2
```

| Step | What happens |
| --- | --- |
| Upload | `BucketDeployment` zips each directory as a CDK asset and unpacks it under the matching key prefix. The asset hash is the directory contents, so an edit does re-upload on the next `cdk deploy`. |
| Chunk | No `vectorIngestionConfiguration` is set, so Bedrock's **default fixed-size chunking** applies. |
| Embed | **Titan Embed Text v2**, 1024 dimensions. |
| Store | One **S3 Vectors** index per knowledge base, cosine distance, with `AMAZON_BEDROCK_TEXT` declared non-filterable so the chunk text does not eat the filterable-metadata budget. |
| Ingest | An `AwsCustomResource` calls `startIngestionJob` — **`onCreate` only**. |

Both data sources are `dataDeletionPolicy: RETAIN`, so a stack delete leaves the vectors rather
than trying to purge an index CloudFormation may already have removed.

## How it gets read back

| Corpus | Reader | Query |
| --- | --- | --- |
| `browsing-history/` | [`BedrockBrowsingKnowledgeBase`](../gateways/personalization-gateway/lambdas/browsing-kb) | A **fixed** retrieval string, `"browsing session product viewed actions"`, plus an equality filter on `customer_id`. The customer's own question never reaches the knowledge base. |
| `faqs/` | [`BedrockTroubleshootingKnowledgeBase`](../gateways/troubleshooting-gateway/lambdas/kb-query) | The caller's query text, no filter. |

Both use `Retrieve`, not `RetrieveAndGenerate` — the agents' own models do the synthesis, so the
guardrails see the finished answer rather than a raw chunk.

## Changing the data

### Adding a customer

Two files, and both are required:

```bash
cat > browsing-history/cust017.txt <<'EOF'
Customer ID: CUST017

- Date: 2024-11-15, Session Start: 09:30
  - Product Browsed: GigaBook Gaming Laptop (prod010)
  - Category: Computers
  - Actions: Compared GPU options; read reviews on thermals
  - Total Clicks: 11
  - Likes on Product Ads: Yes
EOF

cat > browsing-history/cust017.txt.metadata.json <<'EOF'
{
  "metadataAttributes": {
    "customer_id": {
      "value": { "type": "STRING", "stringValue": "CUST017" },
      "includeForEmbedding": true
    }
  }
}
EOF
```

A file without its sidecar is ingested with no `customer_id`, so the filter excludes it from every
query and the customer reads as having no history at all — a silent failure, not an error.

Giving that customer a profile means editing `CustomerRepository`; letting them sign in means adding
them to `TestCustomer.ROSTER` and re-running `./scripts/setup-users.sh`.

### Re-ingesting

`cdk deploy` re-uploads changed files but **does not re-ingest them** — the ingestion custom
resource has an `onCreate` call and nothing else, so a stack update leaves the vector index holding
the previous corpus while S3 holds the new one. Start the job by hand:

```bash
KB=$(aws cloudformation describe-stacks --stack-name KnowledgeBaseStack \
  --query "Stacks[0].Outputs[?OutputKey=='PersonalizationKnowledgeBaseId'].OutputValue" \
  --output text)

DS=$(aws bedrock-agent list-data-sources --knowledge-base-id "$KB" \
  --query 'dataSourceSummaries[0].dataSourceId' --output text)

aws bedrock-agent start-ingestion-job --knowledge-base-id "$KB" --data-source-id "$DS"
```

Swap `PersonalizationKnowledgeBaseId` for `TroubleshootingKnowledgeBaseId` for the other corpus.
Add `--region` to match the deployment. Poll with
`aws bedrock-agent list-ingestion-jobs --knowledge-base-id "$KB" --data-source-id "$DS"`; the job is
done at `COMPLETE`, and its statistics report how many documents were scanned, indexed and failed —
a sidecar that fails to parse shows up there and nowhere else.

Deleting a customer needs the object removed from S3 as well; `BucketDeployment` prunes by default,
but the vectors survive until the next ingestion job reconciles them.

### Verifying

```bash
./scripts/check-infrastructure.sh --verify-knowledge-bases   # both ACTIVE
./scripts/check-subagents.sh --verify-personalization        # history actually comes back
./scripts/check-subagents.sh --verify-troubleshooting        # FAQ answers actually come back
```

The first only asserts the knowledge bases exist and are `ACTIVE` — an empty index passes it. The
two agent checks are what prove the corpus was ingested.

## Things worth knowing

**Every browsing file is one chunk.** The largest is 656 bytes, comfortably inside the default chunk
size, so each customer's whole history is a single vector. That is why the retrieval query can be a
fixed string: there is nothing to discriminate *within* a customer, only the metadata filter picking
the right customer's chunk. It also means `numberOfResults` behaves like a cap on customers, not on
sessions — asking for five sessions from a customer with one file returns one result containing all
their sessions.

**The FAQ answers are identical across all fourteen products.** Every product gets the same warranty
answer, the same third-party-accessory answer and the same user-manual answer, word for word. Fourteen
near-identical passages differing only in the product name is close to a worst case for cosine
similarity — a warranty question will retrieve *a* warranty chunk, and which product it belongs to
is close to arbitrary. `ts_guide.txt` is the file with real per-product content; treat `faq.txt` as
shape, not as a retrieval test.

**`faqs/` splits across chunk boundaries and `browsing-history/` does not.** At ~8 KB, `faq.txt`
becomes several chunks under default fixed-size chunking, and a boundary can land mid-product — so a
retrieved chunk may carry one product's heading over another product's answers. Adding a
`vectorIngestionConfiguration` that splits on the `---` separators is the fix if that starts to
matter; nothing does it today.

**The `prodNNN` ids here are the order system's ids, not the catalogue's.** `prod001`–`prod014`
appear in these files and in `OrderRepository`, but the recommendation gateways key their catalogues
on `sp0NN` and `op0NN`. The only identifier shared across all of them is the **product name string**
— which is also the only key `faq.txt` and `ts_guide.txt` have, since neither carries a product id at
all. Any cross-corpus join a model appears to make is being made on prose.

**Nothing validates any of this.** No schema, no test, no lint. A malformed sidecar, a typo'd
`customer_id`, a session with a field the others do not have — all of it ingests, and the first sign
of trouble is an agent answering confidently about the wrong thing. The ingestion job's statistics
are the only automated feedback there is.

**The corpus is public to whoever holds the id.** The `customer_id` filter is applied by the Lambda,
using the value the agent passed it, and nothing below the agent verifies that value against the
caller's JWT. It is a very effective *scoping* mechanism sitting on an unverified argument — worth
knowing before this pattern is lifted somewhere the caller is less trusted.
