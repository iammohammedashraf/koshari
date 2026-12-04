# DR-004 Card statement issuance trigger

- Status: answered
- Opened: 2026-12-04
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: product direction and financial policy (D-012)
- Authority exercised: Director, on the Owner's request that he weigh in first (Owner via Telegram, 2026-12-04). The class stays Owner; the Director ruled after the Owner asked for his view.
- Related: D-017; D-015; P-13; F-003; F-070; docs/inbox/director.md Entry 005
- Ruling: D-018

## 1. Decision requested
When a card statement becomes frozen: does the user issue it with an explicit action, or does it issue itself when the closing date passes?

## 2. Context and why now
D-017 freezes an issued statement's cycle basis and due date, and the schema stores that snapshot (`issued_statement`). The code has `IssueStatement` but nothing in the app calls it, so the freeze never happens in the user's hands. The statement screen shows the statement that closed most recently and reads the snapshot when one exists. Something has to decide when the snapshot is written.

## 3. Options and consequences

**Option 1: an explicit "Issue statement" action.**
- What it does: once the closing date has passed the statement appears as a draft for review, and it stays a draft until the user presses Issue statement. Pressing it freezes the cycle basis and due date (D-017).
- What it costs: one more deliberate step for the user, and the statement screen needs a draft state and a button.
- Failure mode: a user who never presses the button keeps an unfrozen statement, so its due date can still move if the card's cycle days are changed. The screen must say plainly that the statement is a draft.

**Option 2: automatic issuance when the closing date passes.**
- What it does: the statement freezes itself the first time the app runs after the closing date, with no user action.
- What it costs: less work for the user, but the app writes a frozen financial record on its own, and the freeze happens whether or not anyone looked at the statement.
- Failure mode: a statement freezes with contents the user never reviewed, and any error in the period or the due date is locked in until a correction is made. A wrong freeze is silent, which is the kind of mistake the user has to notice and undo.

## 4. Instinct's recommendation
Option 1 for now. The freeze is a financial commitment about a due date; making it deliberate keeps a wrong one visible and reversible, and it matches how the rest of the app treats money: the user's action is the event.

## 5. Independent reviewer findings
None. This is a product and policy question, not a code review. Implementation PRs carry their own Gemini verdicts.

## 6. Evidence
- Director ruling, quoted from `docs/inbox/director.md` Entry 005 (written by him): "Option 1 — explicit 'Issue statement' action." and "A statement whose closing date has passed should become available as a draft for review, not be issued automatically. The user explicitly issues it after reviewing the statement contents. Issuance is the point at which the statement is frozen, including the applicable cycle basis and due date, consistent with D-017."
- The same entry's boundaries: "Passing the closing date makes the statement eligible for review; it does not itself issue or freeze it." "Do not add an automatic fallback issuance, inferred approval, or an unrequested timeout rule." "Any validation required before issuance should prevent issuing an internally inconsistent statement; do not silently alter posted financial events to make it pass."
- Code: `core-plans/.../plans/CardStatements.kt` (`IssuedStatement`, `statementFor`), `domain/.../UseCases.kt` (`IssueStatement`, `GetCardStatement`), `data/.../Migrations.kt` (`MIGRATION_7_8`).
- Screen: `app/.../ui/CardStatementScreen.kt`.

## 7. Risks, assumptions, unknowns
A draft whose contents the user never reviews stays unfrozen, so its due date is still read from the card's current cycle. The screen has to make the draft state obvious rather than showing a frozen-looking statement. Nothing here changes how posted events or balances are computed.

## 8. Existing rulings touched
D-017 (issued-statement freeze) is the reason the trigger matters; this packet decides when it fires and changes no part of D-017. D-015 forward-only cycle changes stay as they are.

## 9. Ruling

**Answered 2026-12-04. Option 1 selected: an explicit Issue statement action. Recorded as D-018 in `decisions.md`.**

Source: the Director's ruling in `docs/inbox/director.md` Entry 005, written by him, after the Owner asked for the Director's view before deciding. He wrote only the inbox; the `decisions.md` entry was transcribed by Instinct from that entry, which is why D-018 cites Entry 005 rather than the Director's own file write.

What was ruled, in his words:
- A statement whose closing date has passed becomes "available as a draft for review, not issued automatically".
- "The user explicitly issues it after reviewing the statement contents."
- "Issuance is the point at which the statement is frozen, including the applicable cycle basis and due date, consistent with D-017."

His three negatives, kept explicit:
- No automatic fallback issuance.
- No inferred approval.
- No unrequested timeout rule.

Also ruled: passing the closing date makes the statement eligible for review and does not itself issue or freeze it; validation before issuance may refuse an internally inconsistent statement but must never silently alter posted financial events to make it pass.

Implementation: the statement screen shows a closed, unissued statement as a draft with an Issue statement action; pressing it calls `IssueStatement`, which writes the snapshot and freezes the cycle basis and due date. No background job, timer or automatic path writes that row.
