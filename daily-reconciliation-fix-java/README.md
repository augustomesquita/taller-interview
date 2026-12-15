# Daily reconciliation fix

The three problems Finance reported in today's reconciliation are fixed in `Reconcile.java`: amounts are compared
to the cent, returned payments show as `returned`, and a bank line sent twice is counted once.

| File | What it is |
|------|------------|
| [`Reconcile.java`](Reconcile.java) | The fixed reconciliation |
| [`check/Check.java`](check/Check.java) | The interview check for the 3 fixes, plus 35 detailed tests |
| [`FINANCE_REPORT.md`](FINANCE_REPORT.md) | Report for the Finance team: what was wrong, today's results, what to act on |
| [`data/`](data) | Today's ledger and bank files, unchanged |

Run from this folder (Java 17 or newer, nothing to install):

```
java Reconcile.java
java check/Check.java
```

## Flow before and after the fixes

Two flowcharts of `Reconcile.java`. The first is the original code (commit `21376f1`), the second the fixed code
on branch `fix/daily-reconciliation`. Red nodes = bugs, green nodes = fixes.

### 1. Original behavior

```mermaid
%%{init: {"flowchart": {"curve": "linear"}}}%%
flowchart TD
    S["main: load ledger.csv + bank_settlement.csv"] --> SC0["settledCents(bank)"]
    SC0 --> SC1{"next bank row?"}
    SC1 -- "yes" --> SC2{"type == CREDIT?"}
    SC2 -- "no (RETURN)" --> SC1
    SC2 -- "yes" --> SC3["BUG 3: settled[pid] += amount_cents<br/>no trace_id check: duplicated T-5007 counted twice"]
    SC3 --> SC1
    SC1 -- "no" --> B2["BUG 2: RETURN rows never read again<br/>P-1004 cannot become returned"]
    B2 --> L1{"next ledger row?"}
    L1 -- "yes" --> L2{"pid in settled?"}
    L2 -- "no" --> R1["missing_at_bank"]
    L2 -- "yes" --> L3{"BUG 1: Double.parseDouble(amount) == settled cents?<br/>dollars vs cents: 125.5 vs 12550"}
    L3 -- "yes (never)" --> R2["matched"]
    L3 -- "no" --> R3["amount_mismatch"]
    R1 --> L1
    R2 --> L1
    R3 --> L1
    L1 -- "no" --> N1["every settled pid not in results: not_in_ledger"]
    N1 --> P["print results sorted by pid (TreeMap)"]

    classDef bug fill:#fde2e2,stroke:#c0392b,color:#7b1d1d
    class SC3,B2,L3 bug
```

### 2. New behavior (3 fixes)

```mermaid
%%{init: {"flowchart": {"curve": "linear"}}}%%
flowchart TD
    S["main: load ledger.csv + bank_settlement.csv"] --> SC0["settledCents(bank)"]
    SC0 --> SC1{"next bank row?"}
    SC1 -- "yes" --> SC2{"FIX 3: type == CREDIT &amp;&amp; seenTraces.add(trace_id)?"}
    SC2 -- "no (RETURN or repeated trace)" --> SC1
    SC2 -- "yes" --> SC3["settled[pid] += amount_cents"]
    SC3 --> SC1
    SC1 -- "no" --> RS["FIX 2: returned = set of pid with a RETURN row"]
    RS --> L1{"next ledger row?"}
    L1 -- "yes" --> L0{"FIX 2: pid in returned?"}
    L0 -- "yes" --> R0["returned"]
    L0 -- "no" --> L2{"pid in settled?"}
    L2 -- "no" --> R1["missing_at_bank"]
    L2 -- "yes" --> L3{"FIX 1: BigDecimal(amount).movePointRight(2)<br/>.longValueExact() == settled cents?"}
    L3 -- "yes" --> R2["matched"]
    L3 -- "no" --> R3["amount_mismatch"]
    R0 --> L1
    R1 --> L1
    R2 --> L1
    R3 --> L1
    L1 -- "no" --> N1["every settled pid not in results: not_in_ledger"]
    N1 --> P["print results sorted by pid (TreeMap)"]

    classDef fix fill:#e3f6e8,stroke:#1e8449,color:#145a32
    class SC2,RS,L0,L3 fix
```

## What changed

| Fix | Code | Why | Example |
|-----|------|-----|---------|
| 1. Exact amount match | `new BigDecimal(amount).movePointRight(2).longValueExact()` | Ledger is in dollars, the bank in cents. BigDecimal avoids double rounding (19.99 to 1999 exactly), and `longValueExact` fails loudly on fractional cents. | P-1001: 125.50 to 12550, now `matched` |
| 2. Returns | `returned` set from RETURN rows, checked first | A RETURN means the money came back, so it wins over any amount comparison. | P-1004: now `returned` |
| 3. Duplicate traces | `seenTraces.add(trace_id)` guard in `settledCents` | The same trace_id is the same money; different trace_ids for one payment still add up. | P-1007: 250000 cents once, now `matched` |
