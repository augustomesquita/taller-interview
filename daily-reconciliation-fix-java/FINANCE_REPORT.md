# Daily reconciliation fixes — report for the Finance team

Date: 2026-12-15

## Summary

All three problems Finance reported in today's reconciliation report are fixed, and the report now matches what Finance expects. Before the fix, 8 of 10 payments showed `amount_mismatch`; after it, 7 are `matched`, P-1004 is `returned`, and the 2 genuine exceptions (P-1009, P-1010) remain flagged for follow-up.

The fixes are in [pull request #1](https://github.com/augustomesquita/taller-interview/pull/1) and touch only the reconciliation logic. The input files were not changed.

## Background

Each morning the reconciliation compares our ledger (amounts in dollars, e.g. 125.50) with the bank's ACH settlement file (amounts in cents, e.g. 12550). Every payment gets one result: `matched`, `amount_mismatch`, `returned`, `missing_at_bank` or `not_in_ledger`.

Finance reported three problems with today's report:

1. Every payment showed `amount_mismatch`, even clear matches such as P-1001.
2. P-1004 was returned by the customer's bank but was not reported as `returned`.
3. The bank sent the same line twice for P-1007 (trace T-5007), and it was counted twice.

## Issues and fixes

| # | Problem | Root cause | Fix | Payment affected |
| --- | --- | --- | --- | --- |
| 1 | Every payment showed `amount_mismatch` | Ledger dollars (125.50) were compared directly with bank cents (12550), so no amount could ever match | Ledger amounts are converted to whole cents exactly (no rounding, no floating point) before comparing; 19.99 dollars = 1999 cents | All ledger payments found at the bank |
| 2 | Returned payment not flagged | The report ignored `RETURN` lines from the bank | Any payment with a `RETURN` line is now reported as `returned`, ahead of all other results | P-1004 ($1,200.00) |
| 3 | Duplicate bank line counted twice | Every `CREDIT` line was summed, even a repeat of the same trace number | Each bank trace number is counted once; different trace numbers for one payment (split settlements) still add up | P-1007 (would show $5,000.00 settled instead of $2,500.00) |

A ledger amount with fractions of a cent (e.g. 19.995) now stops the run with an error instead of being silently rounded. This is deliberate: money should never be rounded without someone noticing.

## Today's report, before and after

Seven payments that were wrongly flagged now reconcile; the remaining exceptions are real and need Finance follow-up.

| Payment | Ledger (USD) | Bank settled (USD) | Before | After |
| --- | --- | --- | --- | --- |
| P-1001 | 125.50 | 125.50 | `amount_mismatch` | `matched` |
| P-1002 | 19.99 | 19.99 | `amount_mismatch` | `matched` |
| P-1003 | 840.00 | 840.00 | `amount_mismatch` | `matched` |
| P-1004 | 1,200.00 | 1,200.00, then returned | `amount_mismatch` | `returned` |
| P-1005 | 75.25 | 75.25 | `amount_mismatch` | `matched` |
| P-1006 | 310.10 | 310.10 | `amount_mismatch` | `matched` |
| P-1007 | 2,500.00 | 2,500.00 (line sent twice) | `amount_mismatch` | `matched` |
| P-1008 | 64.80 | 64.80 | `amount_mismatch` | `matched` |
| P-1009 | 980.00 | none | `missing_at_bank` | `missing_at_bank` |
| P-1010 | none | 43.00 | `not_in_ledger` | `not_in_ledger` |

For Finance to act on:

- [ ] P-1004: $1,200.00 came back from the customer's bank; collect again or contact the customer.
- [ ] P-1009: $980.00 is in our ledger but the bank has not settled it; confirm with the bank.
- [ ] P-1010: the bank settled $43.00 that is not in our ledger; identify the payment and book it.
- [ ] Earlier reports: if this logic ran on previous days, those reports showed every payment as a mismatch and missed returns and duplicates. Re-run past days if they were used for decisions.

## How the fixes were verified

- Finance's own check script (`check/Check.java`) passes 3 of 3 fixes and confirms today's report is as Finance expects.
- Before the detailed tests below were added to that script, its file fingerprint confirmed the data and check files were unchanged, so the result comes from the fix, not from edited inputs.
- The same script now also runs 35 detailed tests: 35 pass, 0 fail. They cover each business rule, 19 edge cases (one cent over or under, split settlements, partial returns, sub-cent amounts, very large amounts, empty files) and today's real files.

## Limits to be aware of

- A partial return is reported as `returned` for the full payment; the report does not show how much came back.
- A return for a payment that is not in our ledger and has no credit line does not appear in the report.
- If the bank resends a trace number with a different amount, the first line is kept and the second is ignored without a warning.

None of these occur in today's files. If Finance wants any of them handled differently, it is a small follow-up change.
