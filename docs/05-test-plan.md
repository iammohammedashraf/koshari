# 5. Test plan and financial acceptance criteria

Principle: no financial feature is accepted until its worked examples exist as automated tests that fail before the code and pass after. Tests live next to the policy ID.

## 5.1 Layers
1. Unit tests (pure Kotlin): money, rounding, splits, schedule generation, allocation, ledger posting, net worth, Outlook timeline, statement cycles.
2. Property tests: for random events, rebuilt balance equals cached balance, sum of legs is zero, split parts sum to total, reversal returns every balance to its prior value, restore after delete equals the original.
3. Database tests: migrations from every schema version, foreign keys, transaction rollback on a forced mid-way failure.
4. Backup and import tests: round trip, corrupt file, wrong passphrase, tampered hash, newer schema, interrupted restore, import of a real Expensy backup with reconciliation report.
5. UI tests: Compose tests for the main flows in English and Arabic, RTL, large font scale.
6. Emulator run in CI on each push, plus a manual checklist on your Galaxy A55 before every release.
7. Manifest test: no INTERNET permission, backup disabled, package id correct.

## 5.2 Acceptance criteria from the register (extract)

| Policy | Test and exact expected value |
|---|---|
| P-01 | 1,000.00 split by 3 = 333.34, 333.33, 333.33. 0.10 added ten times = 1.00 exactly |
| P-03 | Transfer 5,000.00 with fee 5.00: CIB -5,005.00, Cash +5,000.00, expense 5.00, net worth -5.00. Reverse: all back to the start |
| P-04 | Card purchase 2,000.00 then repayment 2,000.00: expense total 2,000.00, net worth change -2,000.00 once |
| P-05 (B) | 12,000.00 phone, 10% flat fee, 12 months: expense 12,000.00 on day 1, 1,100.00 per month, 100.00 fee expense recognised on each scheduled due date, total expense 13,200.00. Late payment: month-3 instalment unpaid at its due date still recognises the 100.00 fee expense on that date, the 1,100.00 stays outstanding in the liability, and paying it later creates no second expense (total expense still 13,200.00) |
| P-06 | 12,000.00 loan, fixed interest 1,200.00 spread evenly: partial payment 600.00 to row 1 gives interest 100.00, principal 500.00, row 1 still open |
| P-07 | Overpayment rejected. Payoff quote 9,300.00 on principal 9,000.00 and future interest 900.00: interest expense 300.00 |
| P-08 | Lend 3,000.00, collect 1,000.00, forgive 2,000.00: net worth 0, then 0, then -2,000.00 |
| P-09 (B) | 10 members, 1,000.00, turn month 4: net worth effect 0 for months 1 to 10 |
| P-10 | Earmark 5,000.00 on a 20,000.00 account: net worth 20,000.00, free to spend 15,000.00 |
| P-11 | Loan after 3 payments of 1,100.00: liability 9,000.00, commitment 900.00 shown separately |
| P-12 | Deferred (EGP only). 1.0 test: every amount carries the currency code EGP and non-EGP input is rejected |
| P-13 | Closing day 31: Feb 2027 closes 28 Feb. Purchase at 23:59 Cairo time on closing day stays on that statement |
| P-14 | Rent change "this and future" from March leaves January and February untouched |
| P-15 | Food budget 4,000.00 + roll-over 400.00 - spent 3,100.00 = 1,300.00 remaining |
| P-16 | The Outlook example gives lowest balance 300.00 on day 12 and safe to spend 0.00 |
| P-18 | Restoring a deleted transfer with fee restores both or neither |
| P-19 | App 10,230.00 vs bank 10,200.00: one adjustment of -30.00 |

## 5.3 Release gates
Every unit and property test passes. Reconciliation report on your real backup shows only explained differences. Manual A55 checklist signed off by you. No test is skipped or loosened to pass.

## 5.4 Baseline
The old app baseline 1.10.2.1 passed its emulator run (CI run 46742303892). Expensy is not frozen; it keeps developing separately (Telegram 46575898). Koshari's tests are written from the approved policies, not from Expensy's behaviour.
