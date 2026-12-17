# CodeRabbit: peer review partner

Status: in force from 5 December 2026. This document records a role. It is not a ruling, it adds no merge authority, and it changes no financial policy, scope or architecture. Rulings live in [decisions.md](../../decisions.md).

## Authorization

The Owner approved CodeRabbit's promotion and authorized Instinct and the Director to carry out the work. The Director relayed that authorization on 5 December 2026 as "Director authorization: CodeRabbit promotion and onboarding". The Owner is not asked to talk to CodeRabbit or to handle routine configuration of it. Instinct owns every direct conversation with CodeRabbit.

## Role

**Peer Review Partner (second opinion), Koshari.** An early, adversarial review of pull requests, before the separate authenticated exact-head verdict.

Focus:

- Financial correctness and ledger invariants.
- Database persistence, atomicity, migrations, backup and restore.
- Security and privacy.
- Kotlin, Android lifecycle and Compose correctness.
- Arabic RTL, localization and date handling.
- Regression coverage and failure-path testing.
- Maintainability where it affects reliability.

CodeRabbit is asked to label each finding as confirmed (a defect it can show) or speculative (a risk it could not confirm), to lead with material findings, and to avoid style-only comments.

Its review is requested by hand on each substantive pull request (`@coderabbitai review`), and every finding it raises is triaged on the pull request before the merge: verified against the implementation, classified accepted, rejected, deferred or superseded with the evidence and the reason, and recorded with the final disposition and the exact reviewed head (D-035).

Since D-050 the Owner has promoted this from a duty to a precondition: a pull request is not ready for the exact-head verdict until every finding on it is fixed, rejected with a stated reason, or deferred with a stated reason, recorded on the pull request. Its output is no longer optional. That is a change in when the verdict may be asked for, and it is the whole of the change. The triage still gives CodeRabbit no approval, no required check, no gate and no say in the merge, and it changes nothing in the exclusions below. The check no longer stays outside the merge gate in the way this document described: since 9 December 2026 `reviews.fail_commit_status` is on, so a CodeRabbit review that errors fails the `CodeRabbit` check instead of reporting success, and a broken pass can no longer read as a complete one. `CodeRabbit` is not one of main's required contexts today, so a red CodeRabbit check shows on the pull request and does not hold the merge; if it is ever added there, an error would hold the merge until the review is re-run. Its entitlement after 15 December is still unproven, and a vendor that stops reviewing would then hold every pull request at that check; the Owner approved that exposure for the error case on 9 December 2026 in Telegram, and the position is reassessed when the trial ends.

## Exclusions

- **No merge authority.** It does not merge, auto-merge or approve a merge.
- **No approval authority.** It cannot approve, and nothing it reports counts as an approval. The separate authenticated verdict on the exact final head stays mandatory ([D-002](../../decisions.md)), and the `Model:` line inside it is the reviewer's attestation of the selector it ran under, not proof of which model served the request. GPT stays review-only. Instinct stays accountable for implementation, quality and test evidence.
- **No policy authority.** It cannot change financial policy, product scope or architecture, and it is told not to argue with an approved decision.
- **No new permissions.** Its GitHub App installation, its repository selection and its permissions are unchanged by this role. See [application-register.md](application-register.md).
- **No spending.** Free public-repository review only. No credits, no usage-based reviews, no paid on-demand reviews, no Deep Scan, no paid agent products, no subscription, no trial the project chose to start, and no usage-based billing.
- **No gate of its own.** Automatic approvals, a request-changes workflow and new required checks stay off. A failing commit status is now on, so a CodeRabbit error fails the `CodeRabbit` check instead of reporting success. `CodeRabbit` is not in main's required contexts, so that red check does not block a merge today, and a skipped or rate-limited review counts as passing either way. The merge gate stays the required checks, the exact-head verdict and the approval, and CodeRabbit still gives no approval and no say in the merge.
- **No writes.** The finishing touches that can push to a branch (docstrings, unit tests, autofix, CI fix, merge-conflict resolution) are switched off in `.coderabbit.yaml`. Its commands that write code are not used.
- **No unowned backlog.** A finding on merged code is dispositioned within one business day and carries an owner, a follow-up, a slot and a date, recorded in [the backlog index](../audit/2026-12-06-coderabbit-findings-backlog.md) ([D-036](../../decisions.md)).

## Configuration

`.coderabbit.yaml` is the configuration. Its comments say what each part is for. In short: the Chill profile, a concise evidence-first tone, standing review instructions, path instructions for the app, core-money, core-ledger, core-plans, domain, data, core-importer, tests, build files, CI, workflows and docs, and pointers to the decision log, the claims register, the project identity and the governance documents.

## Learnings

Learnings are scoped to this repository (`scope: local`). A learning created from chat waits 30 days before it applies (`approval_delay: 30`), unless Instinct approves or rejects it sooner on the Learnings dashboard. Instinct reviews pending learnings and rejects one-off feedback, inaccurate interpretations and anything that conflicts with an approved decision. A learning created while a PR is open applies only to that PR until it merges, so pending learnings are inspected before the source PR is accepted.

## The clock for a finding on merged code

A finding raised on a pull request that has already merged is verified against the current implementation and dispositioned within one business day of being raised or surfaced (D-036, the Director's ruling of 6 December 2026, Koshari Project Control Room, issue 3, comment 7453972980). Every accepted or deferred finding then gets four things: a named accountable owner, a linked follow-up issue or pull request, an explicit target implementation slot and a target date. Material accepted findings take the earliest suitable engineering slot. A deferred finding states its blocker, its residual risk and the date or condition for reconsideration.

No finding may sit in an unowned or undated backlog, and a disposition record has to let a reader see what was found, what was verified, what was fixed, what remains, who owns it and when it is scheduled without asking anyone. A thread going out of date is not resolution, and a severity label is a triage signal rather than proof that the finding is valid.

The clock does not license working through a risk. A credible unresolved risk to financial correctness, transaction history, data recovery, privacy or security pauses the affected work and escalates under the existing authority rules, whatever the clock says.

The dated record lives in `docs/audit/2026-12-06-coderabbit-findings-backlog.md`, which is the index: every open finding on merged code, with its owner, its follow-up, its slot and its date. Each follow-up issue carries its own rows so it reads on its own.

## When a review publishes, and what a missing pass means

A review takes about four to six minutes from the request to the published review, and a new push to the same pull request cancels the review in flight. The integration records this itself: a head superseded that way carries the check result "Cancelled - Review superseded by a newer commit", with the analysis step completed and the feedback and publish steps skipped. A pull request whose head moves faster than that window finishes with no published review on its final head, and from the outside that looks like an integration that is not posting at all. That is what happened to three pull requests on 6 December 2026, and the cause was the race rather than the entitlement, the installation, the star threshold or the manual trigger: the same repository had twelve reviews published on one pull request that day.

The practice that follows is required of every pull request, and the last of the three points is a rule rather than a practice:

- After the last push to a pull request, leave the head alone long enough for the pass to publish. Merging with the pass recorded as absent is not the alternative it used to be here: a complete pass with every finding dispositioned on the exact head is required before a merge, and the verdict is not asked for until then. Recording an absence is still required when a pass never published, but it records why the merge waited, not permission to merge without one.
- A recorded absence names its evidence from the integration's own records: the check result on the exact head ("Cancelled - Review superseded by a newer commit", "Prior review carried forward", "Review completed"), and whether any review object carries that commit id. A pass that was carried forward is recorded as carried forward and never as a fresh review of the final head.
- A missing pass blocks the merge on a change the Owner has not reserved CodeRabbit out of, because the verdict a merge depends on is not asked for until the pass is complete and every finding dispositioned. **Aligned to D-095 on 17 December 2026:** a change the Owner has reserved out may merge with the missing pass recorded on the pull request, in its body and on the head it applies to, naming what the integration returned. That is not a new rule and it waives nothing on an important change; it is the same settlement `review-procedure.md` now records, and D-095 is its entry. That is the Owner's instruction of 7 December 2026 at 22:02, and it is what `review-procedure.md` sets out as the precondition for the verdict. Where the head's diff contains no file CodeRabbit reviews, the complete pass is the integration's own check completing as "Review completed" with no findings, and a `skipped` check is still a missing pass: a diff of only excluded files would otherwise never satisfy the rule. A missing pass is still never repaired by a paid option and never reconstructed after the fact. D-015 and the exclusions above otherwise stand.

## Evaluation

Over the next ten substantive pull requests Instinct tracks: correct actionable findings; false positives and irrelevant comments; findings that Instinct or Gemini independently confirmed; material defects CodeRabbit caught that others missed; duplicates and noise; and whether retained learnings improve later reviews. The result is a report and a recommendation. It does not extend CodeRabbit's authority.
