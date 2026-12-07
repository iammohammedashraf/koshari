# DR-005 Card statement issued on its closing date

- Status: answered
- Opened: 2026-12-07
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: product direction and financial policy (D-012). D-038 records the Owner delegating D-018 to the Director; this question is the one D-038 left open.
- Related: D-018; D-038; D-017; P-13; F-003; F-070; issue #125
- Ruling: D-044

## 1. Decision requested
Can a card statement be issued on its closing date, or only after that day has ended?

The app currently allows it on the day itself. `IssueStatement` refuses only a closing date in the future (`require(!closing.isAfter(today))`, `domain/.../UseCases.kt:722`), and `CardStatementScreen` picks the closing date with `CardCycle.closingOnOrBefore(today, statementDay)`, which returns today when today is the closing day (`app/.../ui/CardStatementScreen.kt:94`). D-018 and D-038 both say "a statement whose closing date has passed", which reads as strictly after.

## 2. Context and why now
An issued statement is frozen: `saveIssuedStatement` writes the snapshot, `IssueStatement` refuses a second issuance rather than rewriting it, and the app has no re-issue or amend path. The owed-at-closing figure is computed from the ledger at the moment of issuance, and `CardStatements.statementFor` counts every leg dated on or before the closing date (`d <= closing`, `core-plans/.../CardStatements.kt:110`).

So a statement issued at 10:00 on its closing date freezes a total that cannot include anything posted later that day. Nothing in the app can correct it afterwards. That is a wrong number in the user's hands, which is why this is asked before any fix is written rather than after.

## 3. Options and consequences

**Option A: tighten the rule. A statement becomes issuable the day after it closes.**
- What it does: `IssueStatement` refuses a closing date equal to today, and the statement screen shows the closing day as "closes today" with the Issue action unavailable until tomorrow.
- What it costs: one day of waiting before a user can issue. A small code change, a regression test that same-day issuance is refused, and screen copy that states the rule.
- Failure mode: a user who wants to issue on the closing day finds the action missing and may read it as a bug unless the screen says why.
- Condition of taking Option A: the screen has to say plainly that the statement closes today and can be issued from tomorrow, in both languages, wherever the statement appears. A greyed-out button with no explanation would be a worse experience than the defect it removes, so that copy is part of the fix, not a follow-up.

**Option B: move the wording to "on or after the closing date".**
- What it does: same-day issuance stays allowed, and D-018 is amended to say so.
- What it costs: the record then has to say what a same-day statement contains. Two answers exist and both are worse than A. Either the frozen total is whatever had posted when the user pressed the button, which makes the same card, on the same day, produce a different frozen number depending on the hour, or later same-day entries are declared to belong to the next statement, which is a new period rule that has to be written, implemented and tested, and that surprises a user who posts a purchase on the closing date.
- Failure mode: the number in a frozen financial record depends on the time of day it was issued, and the app has no way to explain that to the user after the fact.

## 4. Instinct's recommendation
Option A. It is what D-018 already says, it makes the frozen total unambiguous, and the cost is a single day of waiting. Option B does not remove the problem, it moves it into the period arithmetic.

## 5. Independent reviewer findings
None. This is a policy question about a financial rule, not a code review. The finding itself came from CodeRabbit on #124 (review comment 4816277118) and was confirmed in the code at main `0ec538d`; it is filed as #125.

## 6. Evidence
- Code, verified on `main` at `d446d08`: `domain/.../UseCases.kt:722` `require(!closing.isAfter(today))`; `app/.../ui/CardStatementScreen.kt:94` `CardCycle.closingOnOrBefore(today, card.statementDay!!)`; `core-plans/.../Cards.kt:40` `closingOnOrBefore`, with `CardCycleTest.kt:111` asserting that today's date is returned when it is the closing day; `core-plans/.../CardStatements.kt:110` `if (d <= closing) balanceAtClosing += leg.amount`.
- D-018: "A statement whose closing date has passed becomes available as a draft for review and is not issued automatically." "Passing the closing date makes the statement eligible for review; it does not itself issue or freeze it."
- D-038: repeats "a statement whose closing date has passed", and records that whether the rule tightens or the wording moves is a decision above Instinct's authority, taken before any fix is proposed.
- Issue #125 holds the full write-up and the disposition on #124.

## 7. Risks, assumptions, unknowns
Under Option A the app has no statement to show as issuable on the closing day itself, so the screen has to keep showing the previous statement, or show the closing one as explicitly not yet issuable. Which of those two reads better is a screen decision, not a policy one, and Instinct will pick the clearer one and report it.

Either way the closing day must not look like a broken button. The screen states the rule in the user's language: the statement closes today, it can be issued from tomorrow. If a ruling picks Option A, that copy ships in the same change as the refusal, and a test asserts what the screen draws on the closing day.

Nothing here changes how posted events are counted, how balances are computed, or the due-date rule in D-017.

## 8. Existing rulings touched
D-018 is the rule being clarified, not changed: Option A applies the wording it already has, and Option B amends that wording. D-017's due-date calculation is untouched either way. D-038's authority provenance is untouched: this is the question it deliberately left open.

## 9. Ruling

**Answered 2026-12-07. Option A: a statement may be issued only after its closing date has fully ended. Recorded as D-044 in `decisions.md`.**

What was ruled, carried by the Owner as the Director's decision on the D-018 delegation: a statement may not be issued on its closing date, and not on the morning of it. `IssueStatement` refuses a closing date that is not strictly before today, the screen shows the most recent statement whose closing date has passed, and the screen states the next eligible issuance date in both languages, in the same change as the refusal, with a test on what the screen draws.

The copy condition recorded in section 3 stands as part of the fix: a greyed action with no explanation is a failure mode, not an implementation detail.
