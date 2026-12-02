# Amendment A-01: debt corrections (APPROVED)

Status: approved by the owner (Telegram 50214463, relayed by the Director). Amends the Phase 0 financial policies. The original P-08 decision text in docs/02-policy-register.md stays as written; this amendment adds to it and supersedes only its implied rule that a settlement can never be undone.

Principle: financial history must be correctable, never silently erasable.

## Original P-08 text (kept, unchanged)
- Rules: lending decreases cash and creates a receivable (not an expense). Collection decreases the receivable and increases cash (not income). Forgiving or writing off an amount is an explicit "write-off" expense event. Backdated payments are ordered by date.

## Amendment wording
1. A debt settlement (collection, repayment) and a write-off can each be corrected by an explicit correction action. Nothing else undoes a settlement.
2. A correction reverses the settlement's ledger event and marks the settlement corrected on the debt, in one step. If the ledger refuses the reversal, nothing changes.
3. The original settlement, its ledger event, the reversal event and a correction record (id, settlement, date, reason, reversal event) are all kept. Nothing is deleted or edited in place.
4. Outstanding is recomputed from the settlements that are not corrected. A corrected collection restores the receivable (or liability) and the cash it moved. A corrected write-off restores the receivable and cancels the write-off expense: net worth returns to what it was before the write-off, and the expense is not counted twice.
5. Later settlements stay in force. Correcting one settlement never changes another. Because only the corrected amount is added back to the outstanding, the total of active settlements can never exceed the principal. A corrected debt can be settled again.
6. A correction is allowed only on the current debt snapshot, a debt issued by the ledger, and a settlement not already corrected.
7. The user must confirm. The app shows a preview (settlement, amount, outstanding after, later settlements that stay) and the correction call needs the confirmation from that preview. A confirmation for a different settlement, amount or snapshot is refused.
8. Correcting does not recognise income or expense twice: a collection correction is a transfer reversal (no income), a write-off correction cancels the original expense.
9. Lending and borrowing themselves (the principal) are not corrected by A-01.

## Acceptance tests
- A1 partial settlement: lend 1,000, collect 400, correct: receivable 1,000, cash back, outstanding 1,000; original and reversal events remain; corrected settlement remains in history.
- A2 full settlement: lend 1,000, collect 1,000 (closed), correct: debt reopens, outstanding 1,000.
- A3 write-off: lend 3,000, collect 1,000, write off 2,000, correct the write-off: receivable 2,000, net worth back to the pre-write-off value, Written off net 0.
- A4 dependent later payments: collect 300 then 200, correct the first: outstanding grows by 300, the second stays, outstanding as of a date between them is right, a new collection is accepted.
- A5 double correction is rejected; stale snapshot, forged debt and wrong confirmation are rejected with nothing posted.
- A6 history: ledger events = original + reversal, corrections list holds the record, net worth consistent with integrityCheck.
- A7 borrowed repayment correction restores the liability.
- A8 Gemini 16.1 to 16.3 notes: non-blank tracking account id, counterparty in the fingerprint, blank checks in bindEntityAccount.

## Data-layer note
The correction record, the reversal event and the debt row change must persist in one transaction.
