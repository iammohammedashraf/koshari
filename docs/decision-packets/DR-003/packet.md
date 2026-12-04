# DR-003 Card statement due-month rule

- Status: open
- Opened: 2026-12-04
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: financial policy (D-012)
- Related: P-13; F-003; F-070; D-015; docs/inbox/director.md Entry 001
- Ruling: none yet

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

## 7. Risks, assumptions, unknowns
If an issuer's real schedule cannot be described by a statement day and a due day alone, no grace-period assumption is made; that would need its own ruling. The app shows the stated due date with a weekend note and does not move it.

## 8. Existing rulings touched
D-015 (forward-only cycle change, old purchases keep their statement). Option 3 would extend it. No ruling is changed by this packet.

## 9. Ruling (fill when answered)
Not yet ruled.
