# DR-003 Card statement due-month rule

- Status: answered
- Opened: 2026-12-04
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: financial policy (D-012)
- Authority exercised: Director, under the Owner's explicit delegation for this packet (Owner on Telegram 58696627, 2026-12-04). The packet stays Owner-class; the delegation is why a Director ruling closes it.
- Related: P-13; F-003; F-070; D-015; docs/inbox/director.md Entry 001 and Entry 003
- Ruling: D-017

## 1. Decision requested
In which calendar month a statement's due date falls, and whether an issued statement's due date is fixed or follows later cycle changes.

## 2. Context and why now
P-13 says a closing or due day of 29 to 31 moves to the last day of shorter months and that a weekend due date is shown as stated. It does not say which month the due day falls in. The code (`CardCycle.dueDateFor`) uses: the first occurrence of the due day strictly after the closing date. So the due date can be in the closing month or the next one. Example: closing day 15, due day 5, closing 15 Jan gives due 5 Feb. Closing day 15, due day 25, closing 15 Jan gives due 25 Jan. No change is being made while this is open.

## 3. Options and consequences
1. Keep the current rule: first due-day date strictly after the closing date, clamped for short months. It is what the app does today and what the Director recommends below (Option 1 and the Director's text are the same rule).
2. Always the next calendar month after closing. Simpler to explain, wrong for cards whose due day is later in the closing month.
3. Keep the current rule and also freeze each issued statement's due date, so a later change to statement day or due day never changes past statements. This is a real change: the cycle in force would have to be stored per statement (a schema change). Today, per D-015, a cycle change is forward-only for stored data but the statement view reads the current cycle, so an old statement's displayed closing and due date can move after a change.

## 4. Instinct's recommendation
Option 1 for the due month, since the Director's recommendation matches it. The freeze in option 3 is a separate decision and costs a schema change; Instinct does not recommend building it unless the Owner wants old statements to stay fixed.

## 5. Independent reviewer findings
None yet. The Director's recommendation is provisional, as he states in his entry.

## 6. Evidence
- Director recommendation, quoted from `docs/inbox/director.md` Entry 001 (recommendation only, not a final ruling): "For a statement closed on a particular calendar date, calculate its due date as the first occurrence of the configured due-day that is strictly after that statement's closing date. Clamp a configured day such as 29, 30, or 31 to the last valid day of the target month. This means the due date can fall in the closing month or the following month, depending on the two configured day numbers; do not assume that every statement is due in the next calendar month." He adds: "The rule should be applied to each statement's own closing date, not to the current date or the month in which the user happens to view the card. Once a statement is issued, its due date should remain fixed for that statement; later card-cycle setting changes must not rewrite already-issued statements." He also says it is provisional until pointed at a decision packet. This is that packet.
- Code: `core-plans/.../plans/Cards.kt` `CardCycle.dueDateFor`; tests in `CardCycleTest` and `CardStatementsTest`.
- Policy: `docs/02-policy-register.md` P-13 on the `phase0/pack` branch.
- Ruling: `docs/inbox/director.md` Entry 003 (the Director's own entry) and D-017 in `decisions.md`.

## 7. Risks, assumptions, unknowns
If an issuer's real schedule cannot be described by a statement day and a due day alone, no grace-period assumption is made; that would need its own ruling. The app shows the stated due date with a weekend note and does not move it.

## 8. Existing rulings touched
D-015 (forward-only cycle change, old purchases keep their statement). Option 3 would extend it. No ruling is changed by this packet.

## 9. Ruling

**Answered 2026-12-04. Option 3 selected. Recorded as D-017 in `decisions.md`.**

Source: the Director's ruling in `docs/inbox/director.md` Entry 003, written by him directly. Authorizing role: Director, under the Owner's explicit delegation for this packet (Owner on Telegram 58696627). The packet's class stays Owner; the delegation is the reason a Director ruling closes it.

What was ruled, in his words:
- "For each statement, the due date is the first occurrence of the configured due-day strictly after that statement's closing date. Clamp configured days 29-31 to the last valid month day. The due date may fall in the closing month or the following month; calculate it from that statement's own closing date."
- "Once a statement is issued, preserve its cycle basis and due date. Later changes to the card's statement-day or due-day settings must not change any already-issued statement. This requires storing the applicable cycle snapshot per statement (and the associated schema change)."
- D-017 "extends D-015; it does not replace or invalidate it": the forward-only treatment of future cycle changes stays, and the ruling does not authorize rewriting posted purchases or statements.
- P-13 stays in force: a due date on a weekend or holiday is shown as stated with a note; no adjustment or grace period is invented. An issuer schedule that statement-day and due-day fields cannot represent remains a separate escalation.

Consequence for this packet's recommendation: Instinct recommended option 1 and advised against paying for the freeze (section 4). The ruling takes the freeze as well, so the schema change was built. Section 4 is left as written, as the record of what was recommended at the time.

Implementation: schema 8 adds `issued_statement`, one frozen row per issued statement (statement day, due day, due date, issue time). `IssueStatement` writes it; `GetCardStatement` and `SettleCard.suggestedAmount` read it, so a later cycle change cannot move an issued statement while a statement issued afterwards uses the new settings.
