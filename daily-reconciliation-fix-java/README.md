# Fix the daily reconciliation

Every morning, `Reconcile.java` checks our own record of payments (the ledger, `data/ledger.csv`, amounts in
dollars) against the file the bank sends of the money that actually moved (`data/bank_settlement.csv`,
amounts in cents). Payments go over ACH, the US bank-to-bank system. Each bank line has a trace number
(`trace_id`) that identifies it. A `RETURN` line means the money came back, for example because the
customer's account had no funds.

Run it from this folder:

```
java Reconcile.java
```

Java 17 or newer (a JDK), nothing else to install: no Maven or Gradle. You may use your usual AI tool; we will
watch how you use it. Please think out loud.

## Your task: 8 minutes

The finance team reports **3 problems** with today's report. Fix each one in `Reconcile.java`.
They are independent: you can fix them in any order.

1. **Every payment shows `amount_mismatch`**, even ones that clearly match (P-1001 is 125.50 dollars
   in the ledger and 12550 cents at the bank). Amounts must match to the cent: 19.99 dollars is 1999 cents.
2. **P-1004 was returned** by the customer's bank (there is a `RETURN` line for it), but the report
   does not say `returned`. A payment with a `RETURN` line must show `returned`.
3. **The bank sometimes sends the same line twice** (same `trace_id`, see P-1007). The same trace number is
   the same money and must be counted once, in `settledCents()`. Two different trace numbers for one payment
   are two real parts and both count.

If one problem takes you more than 3 minutes, move on to the next.

At 8 minutes we stop. Then run, from this folder:

```
java check/Check.java
```

It shows which fixes work. Do not edit the `check` or `data` folders.
