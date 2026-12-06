# CodeRabbit: first-pass engineering review partner

Status: in force from 5 December 2026. This document records a role. It is not a ruling, it adds no merge authority, and it changes no financial policy, scope or architecture. Rulings live in [decisions.md](../../decisions.md).

## Authorization

The Owner approved CodeRabbit's promotion and authorized Instinct and the Director to carry out the work. The Director relayed that authorization on 5 December 2026 as "Director authorization: CodeRabbit promotion and onboarding". The Owner is not asked to talk to CodeRabbit or to handle routine configuration of it. Instinct owns every direct conversation with CodeRabbit.

## Role

**First-Pass Engineering Review Partner, Koshari.** An early, adversarial review of pull requests, before the mandatory Gemini review.

Focus:

- Financial correctness and ledger invariants.
- Database persistence, atomicity, migrations, backup and restore.
- Security and privacy.
- Kotlin, Android lifecycle and Compose correctness.
- Arabic RTL, localization and date handling.
- Regression coverage and failure-path testing.
- Maintainability where it affects reliability.

CodeRabbit is asked to label each finding as confirmed (a defect it can show) or speculative (a risk it could not confirm), to lead with material findings, and to avoid style-only comments.

Its review is requested by hand on each substantive pull request (`@coderabbitai review`), and every finding it raises is triaged on the pull request before the merge: verified against the implementation, classified accepted, rejected, deferred or superseded with the evidence and the reason, and recorded with the final disposition and the exact reviewed head (D-035). The triage is a duty on our side to record what was done about a finding. It gives CodeRabbit no approval, no gate and no say in the merge, and it changes nothing in the exclusions below.

## Exclusions

- **No merge authority.** It does not merge, auto-merge or approve a merge.
- **No independent approval.** It is not an independent reviewer. Gemini, through Google AI Studio, remains the sole mandatory independent reviewer, and its explicit verdict on the exact final PR head stays mandatory ([D-002](../../decisions.md)). GPT stays review-only. Instinct stays accountable for implementation, quality and test evidence.
- **No policy authority.** It cannot change financial policy, product scope or architecture, and it is told not to argue with an approved decision.
- **No new permissions.** Its GitHub App installation, its repository selection and its permissions are unchanged by this role. See [application-register.md](application-register.md).
- **No spending.** Free public-repository review only. No credits, no usage-based reviews, no paid on-demand reviews, no Deep Scan, no paid agent products, no subscription, no trial the project chose to start, and no usage-based billing.
- **No gate.** Automatic approvals, a request-changes workflow, a failing commit status and new required checks stay off. Nothing in the merge gate depends on CodeRabbit.
- **No writes.** The finishing touches that can push to a branch (docstrings, unit tests, autofix, CI fix, merge-conflict resolution) are switched off in `.coderabbit.yaml`. Its commands that write code are not used.

## Configuration

`.coderabbit.yaml` is the configuration. Its comments say what each part is for. In short: the Chill profile, a concise evidence-first tone, standing review instructions, path instructions for the app, core-money, core-ledger, core-plans, domain, data, core-importer, tests, build files, CI, workflows and docs, and pointers to the decision log, the claims register, the project identity and the governance documents.

## Learnings

Learnings are scoped to this repository (`scope: local`). A learning created from chat waits 30 days before it applies (`approval_delay: 30`), unless Instinct approves or rejects it sooner on the Learnings dashboard. Instinct reviews pending learnings and rejects one-off feedback, inaccurate interpretations and anything that conflicts with an approved decision. A learning created while a PR is open applies only to that PR until it merges, so pending learnings are inspected before the source PR is accepted.

## Evaluation

Over the next ten substantive pull requests Instinct tracks: correct actionable findings; false positives and irrelevant comments; findings that Instinct or Gemini independently confirmed; material defects CodeRabbit caught that others missed; duplicates and noise; and whether retained learnings improve later reviews. The result is a report and a recommendation. It does not extend CodeRabbit's authority.
