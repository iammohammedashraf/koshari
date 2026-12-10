# 1. Feature inventory and 1.0 scope

Baseline: Expensy-Personal 1.10.2.1 "Ledger Check" (+46), source commit 49c41eeb32bb66dd22a8d3a7a4eaafc90204be41, APK SHA-256 45e73c89f85bb9ee13c2b30cf356c095ba3ea53a97dade620a8df008e59d2ad1 (see section 9). The inventory was built from the app's screens, 30 database tables, settings, services, Android native code and changelog. It describes behaviour only. No code or text is copied into Koshari.

Classes: **IN** = in Koshari 1.0. **IN*** = in 1.0 but the financial behaviour changes (see the policy register). **LATER** = deferred, not in 1.0, not lost. **OUT** = excluded by your instruction or because it conflicts with the rules. Spec origin letter: A present and required, B previously approved, C optional, D upstream-only.

## 1.1 Accounts and money

| ID | Feature in the old app | Class | Notes |
|---|---|---|---|
| F-001 | Cash, bank, wallet and savings accounts, opening balance, colour, order, archive | IN | Archive replaces destructive delete when records depend on the account |
| F-002 | Debit card linked to a bank account (shares its balance) | IN* | Kept as a view of the linked account, never a second balance |
| F-003 | Credit card accounts: limit, statement day, due day, minimum payment, reminders | IN* | Liability model, statement cycles (policy P-13) |
| F-004 | Pay-later accounts (Valu, Fawry+) with parent link and grouping | IN | Treated as card-type liability accounts |
| F-005 | Mobile wallet phone number field | IN | Plain text field |
| F-006 | Exclude account from totals / from bank total | IN | Shown on every total that it affects |
| F-007 | Savings account target, yield, lock-until | IN | Informational fields; no automatic interest postings without your OK |
| F-008 | Gold accounts (karat, grams, gold price) | OUT | Your instruction |
| F-009 | Reconcile account or card balance against a real figure | IN* | Becomes an explicit adjustment event with a reason (P-19) |
| F-010 | Multi-currency accounts | LATER | EGP only in 1.0 (Telegram 46575898). Currency code stays in the data model for future expansion |
| F-011 | Account detail: period strip, filters, search, linked items | IN | |
| F-012 | Net worth with history chart and snapshots | IN* | History derived from the ledger, not stored guesses (P-11) |
| F-013 | Fixed assets list (property, car and similar) | OUT | Your instruction (assets) |

## 1.2 Transactions

| ID | Feature | Class | Notes |
|---|---|---|---|
| F-020 | Income, expense entry with date, note, category, account | IN | |
| F-021 | Numeric keypad with an expression evaluator (12+30*2) | IN | Evaluated in exact decimal, not floating point |
| F-022 | Transfers between accounts, one record, optional fee with fee account | IN* | Fee is a real expense, reversal reverses it (P-03) |
| F-023 | Cross-currency transfer with destination amount | LATER | EGP only in 1.0 |
| F-024 | Split transaction across categories | IN | Splits must sum exactly (P-01) |
| F-025 | Split a payment across several accounts | IN | Covered by backup and trash restore tests |
| F-026 | Edit, delete with undo, trash with restore, auto-delete after N days | IN* | Delete is a reversal event; restore is atomic for every linked record (P-18) |
| F-027 | Bulk edit and bulk date change | IN | Preview first, one database transaction |
| F-028 | Possible duplicate warning | IN | |
| F-029 | Filters: type, accounts (multi), categories, dates, instalments, Gam3ya | IN | |
| F-030 | Search | IN | |
| F-031 | Presets (one-tap saved transactions) and preset carousel | OUT | Your instruction |
| F-032 | Quick-add Android widget, quick settings tile, launcher shortcuts | LATER | Platform extras. Re-offered after 1.0 |
| F-033 | Per-transaction paid-via account (paylater parent) | IN* | Modelled as card or pay-later liability posting |
| F-034 | Notes, auto category suggestion, auto icon by name | IN | Offline keyword scoring kept, Arabic and English |

## 1.3 Categories, budgets, goals

| ID | Feature | Class | Notes |
|---|---|---|---|
| F-040 | Category tree (parent and sub-category), colour, icon, reorder | IN | Icon browser reduced to a smaller offline set |
| F-041 | Default subcategory seed | IN | |
| F-042 | Budgets by category or sub-category, monthly or custom period | IN* | Rules in P-15 |
| F-043 | Roll-over of unused budget | IN* | Optional, shown explicitly |
| F-044 | Budget pacing and safe-to-spend daily allowance | IN* | Uses the chronological model (P-16) |
| F-045 | Budget alerts (notification at thresholds) | IN | |
| F-046 | Savings goals: target, date, monthly target, contributions, withdrawals | IN* | Earmarks, not cash movement (P-10) |
| F-047 | Wishlist and wishlist-to-goal link | OUT | Your instruction |
| F-048 | Shopping lists | OUT | Your instruction. No shopping-list feature exists in this baseline (only a "shopping" category keyword); listed so nothing is ambiguous |

## 1.4 Debts, loans, instalments, cards

| ID | Feature | Class | Notes |
|---|---|---|---|
| F-060 | People you lent to or borrowed from, with folders (Family etc.) | IN | |
| F-061 | Lent / borrowed entries: amount, due date, reminder, notes, currency | IN* | Receivable and payable model (P-08) |
| F-062 | Partial payments and collections, history, overdue flag | IN* | Each payment reduces the balance exactly once |
| F-063 | Debts hub: All, owed to me, I owe, loans | IN | |
| F-064 | Loans: principal, dates, percent or fixed interest, three interest timings | IN* | Stable schedule rows (P-06) |
| F-065 | Loan payments, edit, delete, skip, early payoff | IN* | Overpayment rejected, early payoff explicit (P-07) |
| F-066 | Loan principal received row, interest counted as expense | IN* | Interest and fees expense, principal never expense |
| F-067 | Loan reminders | IN | |
| F-068 | Card instalment plans: price, down payment, fee percent or fixed, count, first date | IN* | P-05 |
| F-069 | Instalment skip/pay progress, early settlement, commitments view | IN* | |
| F-070 | Card statement view, available credit after instalments, settle card | IN* | P-04, P-13 |
| F-071 | Certificates / term deposits with yield collection and early redemption | IN | You approved it for 1.0 (Telegram 46575898). Keep it practical and simple |
| F-072 | Recurring payments and bills: frequency, auto-pay, skip, history, variable amount | IN* | Edit scope this / future / all (P-14) |
| F-073 | Recurring transfers | IN | |
| F-074 | Upcoming 7 / 45 day commitments | IN | |

## 1.5 Gam3ya

| ID | Feature | Class | Notes |
|---|---|---|---|
| F-080 | Circles: amount, members, frequency (monthly, biweekly, weekly), turn month, admin fee, linked account | IN* | Accounting changes (P-09) |
| F-081 | Mark contribution paid creates exactly one transaction, un-mark reverses | IN | |
| F-082 | Payout received, payout log, undo, edit, "received without a transaction" | IN* | |
| F-083 | Skip a period, missed and partial contributions | IN | |
| F-084 | Gam3ya reminders and auto-pay | IN | |

## 1.6 Planning, reports, exports

| ID | Feature | Class | Notes |
|---|---|---|---|
| F-100 | Outlook: payday to payday cash plan, scenarios, reserve | IN* | Rewritten as a dated cash timeline (P-16) |
| F-101 | Financial calendar | IN | |
| F-102 | Insights and statistics: category pie with drill-down, monthly trend | IN | |
| F-103 | Yearly analysis | IN | |
| F-104 | Median and average spend, savings rate with documented denominator | IN (new) | Spec section 6 |
| F-105 | Expensy Wrapped story summary | OUT | Cosmetic. Re-offerable after 1.0 |
| F-106 | Excel export | LATER | Own small XLSX writer, no library |
| F-107 | PDF statement export | LATER | Android platform PDF |
| F-108 | CSV export | LATER | Spec section 6 |

## 1.7 Settings, backup, platform

| ID | Feature | Class | Notes |
|---|---|---|---|
| F-120 | Theme: system, light, dark, AMOLED | IN | |
| F-121 | Accent seed colour and Material You dynamic colour | LATER | |
| F-122 | App font picker (9 fonts) | OUT | Replaced by the one fixed bilingual typography system |
| F-123 | 12 languages | LATER | 1.0 ships English and Arabic only |
| F-124 | Language, number format, week start, default currency, hide balance, display name | IN | Numeral preference added |
| F-125 | Onboarding | IN | Shorter. Accounts, currency, language |
| F-126 | Customisable Home dashboard (widgets, sizes, edit mode) | IN | Essential warnings cannot be hidden |
| F-127 | Customisable bottom navigation | LATER | |
| F-128 | Haptics, daily reminder, notification channels | IN | |
| F-129 | Android home-screen widgets (accounts, budget, add) | LATER | |
| F-130 | JSON backup, encrypted backup (.enc), selective backup, restore, undo last restore | IN* | One backup registry, versioned, local only (section 4) |
| F-131 | Scheduled auto-backup to a chosen local folder | IN | Local folder only |
| F-132 | Importer for the Expensy backup format | IN | Spec section 10.3. Migration preview and reconciliation report |
| F-133 | Importers for TrackWallet CSV and GreenStash | LATER | Upstream-only (class D) |
| F-134 | Online exchange and gold rates | OUT | No internet permission. Manual rates are also LATER with F-010 |
| F-135 | Currency converter screen | OUT | Your instruction |
| F-136 | What's new screen, About, GitHub links, donate link | OUT | Not applicable to a private app. Version and licence notices stay |
| F-137 | App lock / PIN | OUT | Your instruction. Not present in the old app either |
| F-138 | Diagnostics | IN | Local integrity check report. No telemetry |

## 1.8 Totals

IN: 63 items. LATER: 11 (F-010 and F-023 added by your EGP-only decision; F-106, F-107, F-108 and F-127 by D-075). OUT: 11. Total 85 rows. Nothing is unclassified. If you disagree with any row, tell me the ID.

## 1.9 Amendments

Append-only. A later decision that changes a row above is recorded here with its decision ID, and the row above keeps its original wording so the scope as it stood at the time stays readable.

| Date | Decision | Feature | Effect on the rows above |
|---|---|---|---|
| 2026-12-07 | D-049 | F-042 | The row reads "monthly or custom period". 1.0 is calendar-month only: a budget period runs from the first through the last calendar day of a month, with the per-budget start month, the optional roll-over and the P-15 rules unchanged. Weekly, fortnightly and user-defined cycles are deferred beyond 1.0, to be reconsidered after the monthly implementation is validated. F-042 stays IN*. |
| 2026-12-10 | D-075 | F-106, F-107, F-108, F-127 | The four rows read LATER above, and that is the one place this table departs from the wording rule: a class is a cell, not a sentence, and leaving it reading IN would make the table above state a scope the Owner has changed. F-106, F-107 and F-108 were IN, IN and IN (new); DR-007 was ruled by the Owner on 10 December 2026 ("1B and 2A"), so the deferral approved in Director Entry 017 item 5 is carried out, no export ships in 1.0, and the CSV column contract is deferred too: no contract is approved, and the proposed contract goes to the Director as its own ruling before any export implementation starts, with any decision that affects financial meaning or accounting policy going to the Owner. F-127 was IN; it is not built in 1.0, and D-020's two-item Accounts / Statements placeholder stands unchanged. The notes column keeps its original wording on all four rows. |
