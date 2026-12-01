# 2. Financial policy register

Rule for this register: financial correctness beats matching the old app. Every policy below states what the old app does today (read from its source at commit 49c41ee), what is wrong or ambiguous, my recommendation, and a worked example with the numbers checked by script. **The policies have been approved as plans; they are not awaiting approval. They still require implementation and passing tests. Nothing is coded yet.** Amounts are EGP unless stated. Where the old app is fine, I say so and keep it.

Status key: **DECIDED** = you decided it. **DEFAULT** = I will apply the recommendation unless you object, because it is a pure correctness fix with no judgement in it.

## P-01 Money representation and rounding (DEFAULT)
- Old: every amount is a floating point number (`REAL`). Floating point cannot hold 0.1 exactly: 0.1 + 0.2 gives 0.30000000000000004 and ten additions of 0.1 give 0.9999999999999999.
- New: whole minor units as integers (piastres for EGP) plus an ISO currency code on every amount. Rates and interest percentages use exact decimals. Each currency has its own number of decimals (EGP 2, JPY 0, KWD 3).
- Rounding: round half up at the moment a value is posted, never in the middle of a calculation. A total that is split must add back exactly. Rule: split in whole minor units and give the leftover piastres to the first parts.
- Example: split 1,000.00 into 3 equal parts = 333.34 + 333.33 + 333.33 = 1,000.00. Old behaviour would store 333.3333333 three times and the sum can drift.

## P-02 One source of truth: the ledger (DEFAULT)
- Old: balances are stored numbers updated by deltas. Several screens recompute totals their own way. A bug can leave a balance different from its transactions with no trace.
- New: every financial change is a posted event (id, effective date, creation time, type, amount, currency, accounts, links). Events are never edited in place. An edit is a reversal plus a new event, and the original stays visible in the audit trail. Account balances are a cache that can be rebuilt from events at any time. Opening balances are events. The app shows an integrity check: rebuilt balance versus cached balance for every account.
- Example: you correct a 300.00 grocery entry to 350.00. Ledger: original -300.00 (reversed), new -350.00. Balance moves -50.00, history shows both, reports show 350.00.

## P-03 Transfers and transfer fees (DEFAULT)
- Old: transfers are linked records with an optional fee; reversal handling was fixed in 1.10.2.1 for splits. Keep the behaviour.
- New rule: a transfer moves value between your own accounts. It is not income and not expense. A fee is a separate expense with its own fee account. Deleting or reversing the transfer reverses the fee in the same database transaction.
- Example: move 5,000.00 from CIB to Cash with a 5.00 fee paid from CIB. CIB -5,005.00, Cash +5,000.00, expense 5.00 (category Fees), net worth -5.00, income 0.

## P-04 Credit card purchase and repayment (DEFAULT)
- Old: a card is an account with a negative balance. A purchase makes the balance more negative. A repayment is a transfer. This is correct and stays. What changes: statement cycle logic is explicit (P-13) and a card never shows "available" above its limit.
- Example: limit 20,000. Buy 2,000 on the card (expense 2,000, card liability +2,000). Pay 2,000 from CIB later: CIB -2,000, card liability -2,000, expense 0, net worth unchanged at payment. Net worth fell once, on the purchase day.

## P-05 Instalment plans: when is the fee an expense? (DECIDED)
- Old: plan with price, down payment, fee percent or fixed (added once), count, first date. Each instalment posts when paid. The fee is added to the plan and appears as part of each payment, so reports show spending spread over the instalments.
- Problem: the purchase is consumption on the day you buy. Reporting it month by month hides when you actually committed.
- Options: (A) cash basis, expense when each instalment is paid (old). (B) purchase price is the expense on the purchase date, the fee is a separate finance-charge expense recognised in equal shares as each instalment falls due, liability is the unpaid total. (C) everything on the purchase date.
- Recommendation: B. It matches the spec rule "do not create a second expense when the card is repaid" and keeps fees visible as their own line.
- Example: phone 12,000.00, 12 months, flat fee 10% (1,200.00), no down payment. Total 13,200.00, instalment 1,100.00. Under B on purchase day: expense 12,000.00 (Electronics) and liability 12,000.00 (unpaid price). The 1,200.00 fee is not recognised yet. Each month on the scheduled due date: 1,000.00 principal falls due and the 100.00 finance charge is recognised as an expense on that date, whether or not you pay that day. Paying 1,100.00 reduces the liability by 1,100.00. Net worth: -12,000.00 on day one, -100.00 each month on the due date. Over the plan: total expense 13,200.00. Late payment: the month-3 instalment falls due and you do not pay. The 100.00 fee for month 3 is still recognised as an expense on its due date, and the full 1,100.00 (1,000.00 principal + 100.00 fee) stays outstanding in the liability. When you pay 1,100.00 a week later, the liability drops by 1,100.00 and no second expense is created; the total expense over the plan is still 13,200.00. Under A: expense 1,100.00 per month, net worth does not show the 12,000.00 until paid.
- **DECIDED: option B** (purchase expense on the purchase date, financing fee recognised separately across the instalments). Approved by you in Telegram 46575898.
- Confirmed 2026-12-02 (Telegram 46794179): each instalment's finance-fee portion is recognised as an expense on its scheduled due date, regardless of whether you pay on time. If a payment is late, the unpaid fee remains outstanding; paying it later does not create a second expense. Option B is unchanged.

## P-06 Loans: schedule, allocation, interest timing (DECIDED)
- Old: schedule is computed from dates, not stored. Interest is flat (principal x rate x years) or a fixed amount, with three timings: spread evenly, all in the first payment, all in the last. Which instalment a payment belongs to is guessed from the order of payments. The interest part of a payment is its share by order, scaled if the amount differs.
- Problem (spec finding): a backdated or partial payment lands on the wrong period and the interest split is wrong.
- New: the schedule is generated once, stored as rows with stable IDs (period id, due date, principal due, interest due, fees due). Every payment is allocated to specific rows in this order: fees, then interest, then principal, oldest due row first. A partial payment never marks a row complete. Rows can be edited if your lender's schedule differs.
- Interest method: I keep your three timings (flat, matches how your loans are quoted). Declining-balance interest is a later option, not 1.0.
- Example: loan 12,000.00, 12 months, fixed interest 1,200.00 spread evenly. Each row: principal 1,000.00, interest 100.00, total 1,100.00. You pay 600.00 first: allocated to row 1 interest 100.00 then principal 500.00. Row 1 stays open with 500.00 principal due. Old app: the interest share of the 600.00 is a ratio of the payment's position in the order, and the payment can be counted against the wrong period.

## P-07 Loan overpayment and early payoff (DEFAULT)
- Old: since 1.10.2.1 an overpayment is rejected. Keep that.
- New: a payment above the total remaining is rejected with the remaining figure shown. Early payoff is a separate action: you enter the payoff amount your lender quoted. Principal remaining is cleared; any interest rebate or extra charge is an explicit adjustment line. The app never invents a rebate.
- Example: remaining principal 9,000.00, future interest 900.00. Lender quotes 9,300.00 to close. Posting: principal 9,000.00, interest 300.00 as expense, future interest not yet due 600.00 written off as a commitment that ends. Net worth effect: -300.00.

## P-08 Debts and receivables: lent, borrowed, collections (DEFAULT)
- Old: lent and borrowed entries with partial payments. Net worth counts unsettled lent money as an asset and borrowed money as a liability. Correct and kept.
- Rules: lending decreases cash and creates a receivable (not an expense). Collection decreases the receivable and increases cash (not income). Forgiving or writing off an amount is an explicit "write-off" expense event. Backdated payments are ordered by date.
- Example: lend 3,000.00 to Ahmed from Cash: cash -3,000.00, receivable +3,000.00, net worth 0. He pays back 1,000.00: cash +1,000.00, receivable -1,000.00. You forgive the last 2,000.00: receivable -2,000.00, expense +2,000.00 (category Written off), net worth -2,000.00.

## P-09 Gam3ya accounting (DECIDED)
- Old: contributions are cash payments linked to the account. Net worth counts none of the money you have paid in and none of what you still owe. So net worth drops by every contribution, then jumps by the whole pot on payout, and then stays too high until the last payment.
- Options: (A) cash view, as old. (B) claim and obligation view: money paid in before you receive the pot is an asset ("Gam3ya paid in", a claim on the pot). When you receive the pot, that asset is used up and the contributions you still owe become a liability. Admin fee is an expense. Contributions are never counted as expenses.
- Recommendation: B. It also follows the spec: pending unpaid contributions are not assets, and the payout is recorded separately.
- Example: 10 members, 1,000.00 a month, 10 months, your turn is month 4, no fee. Net worth effect of Gam3ya only:

| Month | Paid in | Under A (old) | Under B (recommended) |
|---|---|---|---|
| 1 | 1,000 | -1,000 | 0 |
| 2 | 2,000 | -2,000 | 0 |
| 3 | 3,000 | -3,000 | 0 |
| 4 (pay 1,000, receive 10,000) | 4,000 | +6,000 | 0 (asset 4,000 used up, liability 6,000 opens) |
| 5 | 5,000 | +5,000 | 0 |
| 6 | 6,000 | +4,000 | 0 |
| 10 | 10,000 | 0 | 0 |

Under B net worth never moves unless there is an admin fee, which matches reality: a Gam3ya is a savings and obligation scheme, not income. Cash reports are unchanged.
- Question for you: after you have received your pot, should the remaining contributions count as a liability? I recommend yes, because you owe them. If you prefer them as "commitments only", net worth would show +6,000 until they are paid.
- **DECIDED: option B** (claim and obligation accounting), with the recommended liability treatment. Approved in Telegram 46575898.

## P-10 Savings goals (DECIDED)
- Old: contributing to a goal debits the chosen account and adds to the goal. Goal money is not part of net worth, so contributing 5,000.00 makes net worth drop by 5,000.00 while the money still exists.
- Spec: goals are earmarks of existing assets, not new assets, and must not inflate or deflate net worth.
- New: a goal contribution does not move cash. It earmarks an amount on a funding account. Spendable balance = balance minus earmarks (shown as "free to spend"). Withdrawing from a goal releases the earmark. If you also want to physically move money to a savings account, that is a normal transfer.
- Example: Cash account 20,000.00. Goal "Car" earmark 5,000.00 from this account. Net worth 20,000.00 (unchanged), free to spend 15,000.00, goal progress 5,000.00. Old app: account shows 15,000.00 and net worth 15,000.00.
- **DECIDED: recommended default (earmark model)**. Approved in Telegram 46575898.

## P-11 Net worth definition and history (DEFAULT)
- Net worth = recognised assets minus recognised liabilities, with a breakdown: liquid cash and bank, savings and deposits, receivables, Gam3ya paid-in, card and pay-later liabilities, loans (principal plus interest already due), instalment plans, payables, Gam3ya obligations. Future commitments (interest not yet due, unpaid instalments not yet due) are shown beside it, not inside it.
- Old: loans count total payable minus paid, so future interest is already a liability. Example in P-06: after 3 payments of 1,100.00 on the 12,000.00 loan, old liability is 9,900.00 and new is 9,000.00. Net worth is 900.00 higher; the 900.00 of future interest appears as a commitment.
- History: net worth at any past date is derived from the ledger, not from snapshots taken on certain days.
- Koshari 1.0 is EGP only, so net worth has no foreign-currency part. Foreign-currency valuation is future work and is described only under P-12.

## P-12 Multi-currency and exchange rates (DECIDED)
- Old: conversions use rates downloaded from the internet. If a rate is missing, the amount is silently shown unconverted (100 USD becomes 100 EGP).
- New (future design only, not current behaviour and not part of Koshari 1.0): no internet. Rates are entered by you with an effective date (a rate table). Each foreign-currency transaction stores the rate used and the converted amount, and later rate changes never rewrite history. If a needed rate is missing the figure is marked "rate missing" and excluded from totals with a visible warning. It is never converted 1:1.
- Example (future design only, not in 1.0): you hold 100 USD. Rate 48.50 gives 4,850.00 EGP. You update the rate to 50.25 later: the account now shows 5,025.00 EGP and today's net worth moves +175.00, but the 100 USD purchase you recorded last month still shows 4,850.00.
- **DECIDED: EGP only in 1.0** (Telegram 46575898). No multi-currency or exchange-rate features are built in 1.0. The data model keeps a currency code on every amount so a later version can add them without a rewrite. The rate rules above are kept as the design for that future work.
- Future work only (not current behaviour): foreign-currency amounts in net worth would use the current manual rate and say so on screen.

## P-13 Card statement cycles and dates (DEFAULT)
- A purchase on the closing day belongs to the statement that closes that day. A closing or due day of 29 to 31 moves to the last day of shorter months. Dates are stored as local calendar dates (Africa/Cairo) plus a UTC creation time, so daylight saving changes never shift a purchase to another day. If the due date falls on a weekend or holiday, the app still shows the stated date and adds a note, it does not guess the bank's rule.
- Example: closing day 31. February 2027 closes on 28 February, April on 30 April.

## P-14 Recurring payments: what an edit changes (DEFAULT)
- Edit asks once: this occurrence only, this and future, or the whole series. Past posted occurrences never change. Skipped occurrences are recorded as skipped and count as paid progress for instalments and loans only, not for expenses.
- Example: rent 6,200.00 changes to 6,500.00 from March. Choose "this and future" on 1 March: January and February stay 6,200.00.

## P-15 Budgets (DEFAULT)
- Counted: expenses and loan interest and fees by category. Not counted: transfers, loan principal, card repayments, savings earmarks, receivable lending. A split transaction counts each split in its own category. Roll-over is optional per budget and shows the carried amount. A sub-category rolls up into its parent.
- Example: budget Food 4,000.00. Spent 3,100.00. Last month unused 400.00 with roll-over on. Allowance 4,400.00, remaining 1,300.00.

## P-16 Outlook and safe-to-spend (DECIDED)
- Old: for each month, safe to spend = opening balance + expected income - commitments - reserve. It subtracts everything in one step, so it cannot see that the balance dips low before payday.
- New: a dated timeline from today to the next expected payday: starting liquid cash (credit limits excluded), then each dated inflow and outflow in order. Safe to spend now = lowest projected balance on the timeline minus reserve, never below zero. It shows the lowest balance, its date and the cause. Expected income is a separate, labelled line, included only on its date and with an optional confidence haircut. Three scenarios: Expected, Conservative (uncertain income excluded) and What-if.
- Example: cash 5,000.00, reserve 500.00. Day 3 bill -3,000.00, day 10 salary share +2,500.00, day 12 rent -4,200.00, day 20 salary +12,000.00, day 25 bill -800.00. Old formula: 5,000 + 14,500 - 8,000 - 500 = 11,000.00 "safe". New: balance after day 12 is 300.00 (lowest), which is 200.00 below your reserve, so safe to spend today is 0.00 and the screen shows a shortfall warning on day 12.
- **DECIDED: approved** (chronological lowest-balance rule), Telegram 46575898.

## P-17 Expected income versus received income (DEFAULT)
- Salary is a recurring expected income. It becomes income only when you confirm it received. Until then it appears only in Outlook, labelled expected. Irregular income is excluded from Conservative scenarios.

## P-18 Delete, trash and restore (DEFAULT)
- Delete posts reversal events and moves the record to trash. Restore re-posts all linked records (fee, splits, Gam3ya payment, loan payment, instalment) in one database transaction for every member of a group. If any part cannot be restored the whole restore is refused with the reason. Purge deletes permanently only the trash entry.

## P-19 Reconciliation and adjustments (DEFAULT)
- You can enter the real balance from your bank or wallet. The difference becomes one adjustment event with a reason and date. The app never changes a balance without an event.
- Example: app says 10,230.00, bank says 10,200.00. Adjustment -30.00, category "Reconciliation difference", counted in cash flow but not as spending unless you pick a category.

## P-20 Interest and fee postings (DEFAULT)
- Loan interest and bank/transfer fees are expenses and appear in category reports. Loan principal, card repayments and transfers are not. Savings yield credited by a bank is income when you record it; the app does not post yield by itself.

## Register summary
- **Status update:** you approved all recommended defaults and the open policies on 2026-12-01 (Telegram 46575898), including P-05 option B, P-09 Gam3ya, P-16 chronological safe-to-spend. P-12 reduced to EGP only. Policies are approved as plans. Each is still proven by tests before its feature counts as done.
- Formerly open: P-05, P-06, P-09, P-10, P-12, P-16. P-06 and P-10 were approved as recommended.
- Defaults that apply unless you object: P-01, P-02, P-03, P-04, P-07, P-08, P-11, P-13, P-14, P-15, P-17, P-18, P-19, P-20.
- Each policy becomes a set of executable acceptance tests (section 5) before the feature is coded.
