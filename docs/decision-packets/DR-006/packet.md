# DR-006 Budget periods: merge authority and the two limits that stay in 1.0

- Status: answered
- Opened: 2026-12-10
- Requested by: Instinct, at the Owner's instruction of 10 December 2026
- Approval class: Director
- Authority required: Director, on both counts. The first question is the reading of D-039 item 4, which is the Director's own ruling and names the money-arithmetic exception. The second is put at the Owner's instruction as his question, and it asks whether two limits in the change are acceptable for 1.0; it changes no financial policy and adds no scope.
- Related: PR 259; D-049; D-039; D-012; F-042; P-15; P-16; issue #3
- Ruling: D-066 in `decisions.md` (Director's ruling of 10 December 2026, Control Room issue 3, comment 7577805349)

## 1. Decision requested
Two questions, both about PR 259 (D-049, F-042 budget periods), which is complete and gated on head `e5d296733468ae8092f3c8d3f203731c1b2349f3`.

First: does this change fall inside the money-arithmetic exception in D-039 item 4, so that it waits for the Owner's click before merging, or does it merge under D-039 item 3, the ordinary rule for an agent merge, once every required check is green on the exact head and the verdict names that head?

Second, asked at the Owner's instruction: are the two limits in section 3 acceptable for 1.0 exactly as they stand, so PR 259 merges with them, or must either be addressed before it merges, and if so which one and how?

## 2. Context and why now
The pull request is finished and its gate is closed: five required checks green on the head, CodeRabbit's pass complete with every finding dispositioned, the exact-head verdict APPROVE, and the Code Owner approval on the same commit. The only thing between it and a merge is the authority question in section 1, which the documents do not settle for Instinct.

D-039 item 3 lets an agent take its own pull request through to merge with no human click when the required checks are green on the exact head, the verdict names that same head, and the change touches nothing that guards the gate. Item 4 keeps the Owner's click for two classes: anything under the workflow files, branch protection or the ruleset, and anything touching the money arithmetic. The first of those is no longer read as written: D-042, ruled on 7 December 2026, moves workflow and governance-file changes to autonomous execution under six conditions, keeps any change to the required-check set, branch protection or the ruleset with the Owner as a decision (condition 5), and leaves the Owner's authority over the money arithmetic unchanged (condition 6). So the only class that bears on this pull request is the second, and it touches neither part of it: `core-plans` is untouched by the diff and the P-15 calculation in `core-plans/src/main/kotlin/com/instinctappsv8/koshari/plans/Budgets.kt` is used as it stands. What it does add is a financial feature on top of that calculation, which is why the class is not obvious and why it is being asked rather than assumed.

The second question is not a defect. It is two limits that a reader will meet, and the Owner asked for them to be put to the Director before the change lands rather than discovered after it.

## 3. Options and consequences

### Question 1, merge authority

**Option A: the ordinary rule. PR 259 merges under D-039 item 3 with no human click.**
- What it does: Instinct merges on the gate that is already closed, and the ruling is recorded in `decisions.md` before the merge.
- What it costs: nothing further; the merge happens as soon as the ruling is recorded.
- What it risks: if the Director reads the money-arithmetic exception more widely than this packet does, a feature that displays budget figures lands without the Owner's click. That is the cost of getting the reading wrong, and it is why the question is his.

**Option B: the exception applies. The merge waits for the Owner's click.**
- What it does: the head stays still, the Owner is asked, and the merge happens when he answers.
- What it costs: a wait, and the risk that the head moves for an unrelated reason while it waits, which would need a fresh verdict.
- What it risks: none to the code. It is the more conservative reading.

### Question 2, the two limits

**Limit 1: a budget cannot be changed once it is set.** The form offers only expense categories that do not already have a budget, so a limit or a roll-over flag is changed by Remove and then set again. Nothing in the pull request overclaims this; its description says the screen has "a form to set one".

If the Director rules this must be closed before the merge, the work is: the form lists every expense category, shows the stored budget for the one selected, and `SetBudget` writes the replacement it already writes (it is already an upsert on the category), plus a screen test for editing a limit and for flipping roll-over. That is a small change to one screen and its test, not a change to the store, the migration or the domain, and it would move the head, so it would need a fresh verdict and a fresh pass.

**Limit 2: weekly, fortnightly and user-defined cycles are deferred past 1.0.** That deferral is D-049's own and is recorded in `docs/01-feature-inventory.md` section 1.9. The screen offers calendar months only and has no cycle control.

If the Director rules this must be closed before the merge, it is not a small change and it is not in this pull request's scope: P-15's calculation is `YearMonth`-based throughout, so arbitrary cycles mean a new period model, new roll-over semantics, new pacing, and a rewrite of the calculation and its tests. D-049 deferred exactly this on the ground that it would expand the period and roll-over model before the monthly behaviour is validated.

## 4. Instinct's recommendation
Instinct's read, offered as a reading and not as a decision: question 1 is Option A, the ordinary rule. The exception in D-039 item 4 exists to keep a human in the loop where a wrong number could reach the user through arithmetic nobody checked; here the arithmetic is the reviewed P-15 calculation, unchanged, with its own tests, and this change only stores a limit and draws what that calculation returns. If the Director reads it the other way, Option B costs a wait and nothing else.

On question 2: both limits are acceptable as they stand. Limit 1 is a convenience the user pays for with one extra Remove, not a wrong number; closing it is a small, contained change if he wants it closed. Limit 2 was deferred by the ruling itself, and closing it would be a different feature, not a completion of this one.

## 5. Independent reviewer findings
Gemini, through Google AI Studio on the config-h profile, reviewed head `e5d296733468ae8092f3c8d3f203731c1b2349f3` against base and merge base `86c7d62ee4baadcd26ce49cf254fdde9a5e21296` and returned APPROVE with no findings: PR 259 comment 7573237753. The selector configured for the run was `gemini-3.5-flash-lite`; the answer's own model line claimed `claude-3-5-sonnet`, recorded as its claim and not as proof of what served the request.

CodeRabbit's pass on that head is complete and every finding it raised across the pull request's four heads is dispositioned on the pull request: fifteen findings, record at comment 7573064717. The Code Owner approval is review 6272974624 on the same commit.

## 6. Evidence
- Pull request: https://github.com/iammohammedashraf/koshari/pull/259
- Merge-authority request, as posted on the Control Room: https://github.com/iammohammedashraf/koshari/issues/3#issuecomment-7577618209
- The two limits, as posted on the Control Room: https://github.com/iammohammedashraf/koshari/issues/3#issuecomment-7577658902
- Control Room: https://github.com/iammohammedashraf/koshari/issues/3
- Verdict: PR 259 comment 7573237753, APPROVE, head `e5d296733468ae8092f3c8d3f203731c1b2349f3`.
- Finding dispositions: PR 259 comment 7573064717.
- Ruling that governs the period: D-049, from the Director's ruling on issue 3, comment 7474399887, section 4.
- Deferral record: `docs/01-feature-inventory.md` section 1.9.
- The exception being read: D-039, items 3, 4 and 5, in `decisions.md`.
- The unchanged calculation: `core-plans/src/main/kotlin/com/instinctappsv8/koshari/plans/Budgets.kt` and the `core-plans` tests, not touched by this diff.

## 7. Risks, assumptions, unknowns
The head is `e5d2967` and does not move while this is open; any commit to the branch would stale the verdict and need a fresh review. The assumption behind question 1 is that "touching the money arithmetic" means changing how money is computed, which this does not, rather than adding any feature that displays money. If that assumption is wrong, the answer is Option B and the cost is a wait. Nothing here is reversible in the sense of a rollback question: no merge has happened, and the branch can be abandoned at no cost.

## 8. Existing rulings touched
D-039 is read, not changed. D-049 is confirmed as written, not amended. If the Director rules that limit 2 must be closed before the merge, that would supersede D-049's deferral and would need its own entry naming D-049.

## 9. Ruling (fill when answered)
Answered 10 December 2026 by the Director (Control Room issue 3, comment 7577805349; disposition to Instinct at pull request 260, comment 7577807531). Recorded in `decisions.md` as D-066, which is the source of truth for what was decided and is not copied here.

Question 1: Option A. PR 259 is within D-039 item 3 and needs no separate Owner click, because the money-arithmetic exception in item 4 means changing the financial calculation or its governing arithmetic rules, not adding the persistence and presentation path for a calculation already decided. The ruling states that the distinction is narrow.

Question 2: both limits accepted for 1.0. Limit 1 stands as an accepted limitation and no edit screen is to be added; the ruling corrects this packet's account of it, and the correction is recorded in D-066: Remove deletes the stored row and SetBudget starts the replacement at the month selected on the screen, so earlier months lose that budget's status, while preserving the old start month would apply the new limit retrospectively. A proper edit and history model needs an explicit effective-period rule and versioned budget history. Limit 2 stands: D-049's deferral is unchanged.

Before PR 259 merges: the D-058 readiness statement on that pull request, and this ruling recorded in `decisions.md` and pointed to from here and from `INDEX.md`.
