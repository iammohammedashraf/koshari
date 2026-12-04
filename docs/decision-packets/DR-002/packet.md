# DR-002 Card minimum payment

- Status: answered
- Opened: 2026-12-04
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: financial policy (D-012)
- Related: F-003; F-070; D-015; Step 2.3
- Ruling: D-016 in decisions.md. Owner, Telegram message 58591424, 2026-12-04 3:35 PM (Africa/Cairo), option 3

## 1. Decision requested
How the app should know a card's minimum payment for a statement.

## 2. Context and why now
F-003 lists a minimum payment on credit cards. Policy P-13 and the pack give no formula, and D-015 left it unbuilt pending a ruling so that no number is invented. Statement view and settle card were built without it.

## 3. Options and consequences
1. Percentage of the statement total with a floor. The app computes the minimum. Risk: issuers differ, so the figure can be wrong, and a wrong minimum can lead to a missed payment and late fees.
2. Fixed amount set per card. Simple, but it goes stale as the balance changes and still is not the issuer's figure.
3. No formula. The user enters the minimum exactly as printed on the issuer's statement, stored per statement. The app never derives it. Consequence: the figure is always the issuer's, at the cost of one manual entry per statement.

## 4. Instinct's recommendation
None recorded before the ruling. The Owner chose directly.

## 5. Independent reviewer findings
None for the decision itself. The implementation is reviewed on its PR.

## 6. Evidence
- Owner Telegram message 58591424, 2026-12-04 3:35 PM, answering a numbered choice.
- decisions.md D-015 (minimum payment held back) and D-016 (this ruling).

## 7. Risks, assumptions, unknowns
The user must type the figure each statement; until entered the app shows no minimum. The app does not check the entered figure against the balance. It stores exactly what was typed, including zero.

## 8. Existing rulings touched
D-015 said minimum payment was not built and awaited a ruling. D-016 resolves that clause only. The rest of D-015 is unchanged.

## 9. Ruling
Date: 2026-12-04. Role: Owner. Source: Telegram message 58591424, 3:35 PM. Decision: option 3, no app-defined formula, the user enters the minimum payment exactly as shown on the card issuer's statement. Recorded as D-016. Approved.
