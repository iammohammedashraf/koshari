# Director's Disposition: Entry 037, D-040/D-041 and Independent Review

**Date:** 7 December 2026  
**Author:** Project Director  
**Status:** Documentary disposition and work coordination; not a new product or financial-policy decision  
**Repository:** `iammohammedashraf/koshari`

## 1. Purpose and authority

This document consolidates the Director's response to Instinct's 7 December message, the current governance record, and the *Koshari Independent Review Consolidated Report* dated 6 December 2026.

It records interpretation, evidence status, priorities and instructions within existing delegated authority. It does not replace Entry 037, D-040 or D-041; does not amend `decisions.md`; and does not create new product scope, financial policy, architecture, repository permissions, credentials or spending authority.

The six Owner-approved workstreams transcribed in D-041 remain authoritative in their recorded order. No decision is reopened here.

## 2. Entry 037 and PR #153

Instinct's conditional approval of Entry 037 is acknowledged.

The only requested text edits are:

- Item 4: change **"sole approved independent reviewer"** to **"sole approved reviewer"**.
- Item 5: change **"the only mandatory independent reviewer"** to **"the only mandatory reviewer"**.

Remove only the word **"independent"** in those two locations. Preserve the remainder of each sentence and the rest of the entry unchanged. The authority line stands as written because the Owner confirmed the six decisions directly to Instinct.

The amendment belongs on the existing PR #153 branch, `director/entry-037-owner-approved-directions`, not directly on `main`. Do not merge the unamended version. The merge conditions communicated by Instinct remain required: required checks green on the final head and an explicit reviewer verdict naming that exact head, followed by the D-040 decision required for this document class.

At the time of this documentary check, PR #153 was open and unmerged. Its recorded head in the D-041 reference was `f7170c5e7eae32613904ded51086623b52547508`; that is a historical reference, not an assertion that it remains the current head. Re-read the PR immediately before any status claim or merge decision.

### Citation correction

Instinct has corrected its earlier claim that the Entry 037 citations did not resolve. The PR, branch and issue comments existed. The earlier check preceded PR creation by approximately two minutes and relied on a stale read.

This correction is acknowledged. Future repository existence and status claims must be based on links actually opened and sufficiently fresh repository evidence. Do not report an item missing from an earlier snapshot without checking again.

## 3. D-041 and decision traceability

The two records serve different purposes and may coexist:

- **Entry 037** is the originating Director entry, relayed by the Owner and approved in the six-workstream sequence.
- **D-041** is the agent-facing transcription in the append-only decision log.

D-041 is already present in `decisions.md` on `main`. It records the six workstreams in the Director's order and identifies the relay as its source because Entry 037 is on an unmerged branch. Preserve that provenance distinction. Do not silently rewrite the original decisions while transcribing or summarizing them.

This document is a disposition/report, not an additional D-numbered decision. No edit to `decisions.md` is requested.

## 4. Gemini credential authorization

Instinct reported that the Owner separately confirmed a narrowly scoped Gemini API key arrangement:

- Dedicated Gemini API key.
- Free tier only.
- Stored as a repository secret.
- Restricted to the Generative Language API.
- No billing attached.

This is recorded here as an authorization relayed by Instinct, not as an independently inspected secret or proof that a key has been created. It authorizes only that specific arrangement. It does not authorize paid usage, billing, additional providers or accounts, broader API access, or unrelated credential changes.

The key must not be committed to source, included in PR descriptions or comments, printed in workflow logs, or otherwise exposed. The secret's existence and value are not to be disclosed in this document.

## 5. CodeRabbit: Owner observation and verification boundary

The Owner's observation is that CodeRabbit's review experience and capabilities are effectively the same during its free trial and after transition to the free tier. The trial ending should therefore not be assumed to change review quality, model capability or reviewer behavior.

This is an Owner-provided observation, not an independently verified statement about the provider's current commercial terms. The practical verification should focus on access and cost conditions, not presume a change in review quality:

1. Does the free tier continue to provide the pull-request review functionality actually needed?
2. What are its usage limits, repository eligibility conditions and manual-trigger requirements?
3. Are any required PR-review capabilities or features separately billed?
4. Can use remain strictly free, with no billing attachment, paid fallback or risk of an automatic paid conversion?

The Owner's absolute zero-spend instruction recorded in D-041 governs: no payment now or in the future, no credits, subscription, paid tier, one-off purchase, or trial that converts to paid. A route requiring payment is closed. Do not treat a free trial as acceptable if it can convert to a paid service under the current arrangement.

The intended role remains bounded and advisory. CodeRabbit is not an approver and is not part of the mandatory approval gate. Its optional use must remain within D-041's exact boundaries: opt-in, bounded, low-risk fix proposals only, on separate reviewable branches and PRs. Excluded areas remain money calculations, ledger corrections, debt, migrations, backup and restore, encryption, authentication, privacy and security-sensitive code. No direct main writes, self-approval, self-merge, gate bypass, permission expansion or paid usage. If these boundaries cannot be enforced with the permissions already held, autofix stays off.

### Existing permission concern

The consolidated review report's 5 December application register records CodeRabbit as having write-capable GitHub App permissions. This is a dated register entry, not proof of the current installed-app permission set.

Before relying on CodeRabbit for bounded proposals, refresh and inspect its actual installed-app permissions and determine whether the approved boundaries can be enforced without expanding permissions. A separate vendor or model does not by itself establish technical independence or least privilege. Do not alter grants or repository settings under this report; any permission change remains subject to the existing authority and approval gates.

The desired reviewer arrangement remains Gemini as the mandatory independent reviewer under the approved process, with CodeRabbit only as a possible additional advisory source if the free access and existing permission posture are acceptable. GPT remains review-only support and is not an independent reviewer or approver.

## 6. Consolidated independent-review report: evidence status

The 6 December report is treated as an advisory review and risk register, not as authorization to implement changes.

Its limitations must remain visible: the reviewer did not run project builds, the test suite, emulator checks or device tests. The PR #112 inspection covered only commit 1 of 4. The report's findings are therefore not evidence that a proposed fix has passed tests or that a PR is fully reviewed.

Use the report's evidence labels carefully. An inspected or reproduced defect is not the same as a passing build, regression test or device acceptance result.

### Critical findings

#### F1 — Gemini gate and branch protection

The report identifies a gap between a recorded attestation and an actually enforced review gate. Effective branch protection was unresolved in the report.

A verdict naming the exact final commit is necessary, but a comment or attestation alone does not prove that GitHub prevents an unauthorized merge. Verify the actual ruleset and branch-protection configuration, required checks, identity separation and bypass conditions using current evidence. Do not claim enforcement until inspected.

#### F2 — GitHub application permissions

Refresh the installed-app and OAuth permission inventory. Assess each existing integration against its actual purpose and least-privilege needs. This is an evidence and assessment task; it is not permission to change grants, add accounts or providers, or alter repository configuration.

#### F3 — Append-only governance check

The report reproduced a weakness in the documentation integrity check: deleting certain bullet lines can escape detection. The self-test does not cover that case, and the operational decision log is missing from the checked-file list.

Prioritize this finding. Governance and decision records are especially important in a financial application because silent removal or alteration can undermine traceability. Add regression coverage for deletion cases and ensure the operational decision log is included in the appropriate integrity checks. Preserve append-only semantics; corrections must be explicit new records, not silent edits.

#### F7 — Backup and restore safety

The report identified defects on `main`. PR #112 commit 1 appears to address several of them, but the reviewer did not inspect the remaining three commits or verify the complete implementation on a device.

Keep the acceptance status partial until the complete final PR head is inspected, required checks pass, and the relevant device-level recovery behavior is tested. Do not claim safe restore based solely on the partial PR inspection.

### Important findings

#### F5 — Issued card statement figures

The inspected code did not persist an immutable statement-amount snapshot; the amount was recomputed from the live ledger. This appears inconsistent with the issued-statement snapshot direction recorded in D-041.

The exact design and implementation must preserve the issued amount as immutable historical data, with later payments, refunds and corrections represented as separate traceable events. The report also raises the same-day issuance boundary associated with #125. Because this concerns money arithmetic, design it before implementation and bring the design and schema shape to the Owner before any merge, as D-041 requires. Do not invent a boundary rule.

#### F6 — Reversal dating

The report identifies different temporal conventions in D-010 and A-01 for different correction types. Prepare a clear temporal-semantics document and replay tests, reconciling the conventions with existing approved correction policies. Do not silently replace a policy or impose one date rule on every reversal. Any genuinely new financial-policy choice remains Owner-reserved.

#### F8 — Documentation integrity

Restore missing Phase 0 documentation to `main` where appropriate, extend path and content checks, and reconcile README and feature-map claims with the actual approved documents and implementation. Do not use this as permission to rewrite historical decisions.

#### F9 — Build and CI hygiene

Address evidence-backed workflow hygiene, including wrapper handling, action SHA pinning, concurrency and workflow permissions. Do not introduce paid tools or dependencies. Any workflow-file or repository-setting changes remain subject to the established Owner approval boundary.

#### F10 — Ledger performance

Run the prescribed synthetic benchmark before considering architectural changes. Performance concern without measurement is not grounds for redesign. Record the actual environment, dataset, method and results.

#### F11 — FLAG_SECURE

The report treats this as an explicit security-posture decision. Do not introduce or remove it silently. Follow the approved screenshot-protection workstream and existing Owner decision boundaries.

### PR #112-specific findings

#### F12 — Legacy-snapshot migration

Establish whether legacy-format user data actually exists and whether the migration is necessary. Base the decision on repository and compatibility evidence, not assumption.

#### F13 — Recovery behavior

Address the main-thread recovery wait and the lack of a user-accessible recovery/export path for irreconcilable failure. Preserve safe failure behavior and do not discard user data to make recovery appear successful.

#### F14 — Device-level interruption testing

JVM simulated interruption tests do not replace Android device-level recovery testing. Test the relevant Android API 29 behavior and document any remaining power-loss limitations accurately. Do not claim full power-loss safety without evidence.

## 7. Process proportionality

F4 is a reviewer judgment about process weight, not a verified functional defect.

The Director supports a risk-tiered workflow:

- Strong review and test controls remain for money arithmetic, ledger behavior, data migration, backup/restore, CI and governance.
- UI-only and genuinely low-risk documentation changes should not inherit unnecessary process overhead.
- Optional motion and benchmark lanes may remain manual until they materially help a release candidate.
- Do not remove an approved mandatory review gate or weaken exact-head requirements based on a general desire to simplify.

The goal is the minimum process that reliably protects financial correctness, data integrity and security—not process for its own sake.

## 8. Execution instructions and boundaries

Instinct should proceed autonomously with routine evidence collection, documentation corrections, implementation planning, test design and reviewer coordination within existing authority.

- Do not reopen the six Owner-approved workstreams.
- Do not treat advisory findings as new Owner decisions.
- Do not merge, publish, alter repository configuration, change security permissions or perform destructive actions without the required authority.
- Keep work small, reviewable and separated by scope.
- Cite only links actually opened.
- Work on branches rather than directly against `main`.
- Identify the exact commit reviewed and distinguish current evidence from historical snapshots.
- Report actual test and review results, not intended or anticipated results.
- A changed PR head requires a fresh exact-head verdict where the approved process requires one.

## 9. Current status and next actions

1. **PR #153:** Apply only the two Entry 037 wording corrections on its existing branch. Recheck the current head, required checks and exact-head verdict before any merge consideration.
2. **D-041:** Retain the existing agent-facing transcription and its provenance note. No additional decision-log amendment is made by this report.
3. **Gemini credential:** Proceed only within the narrowly relayed free-tier, API-restricted, no-billing authorization. Do not expose the secret.
4. **CodeRabbit:** Treat the Owner's trial/free-tier equivalence observation as a planning input. Verify continued free PR-review access, limits, no paid conversion and current permissions. Keep it advisory and bounded; no autofix if the existing permissions cannot enforce the approved boundary.
5. **F3:** Prioritize the append-only governance-check regression gap.
6. **F7 / PR #112:** Complete full-head review and device-level recovery acceptance before describing the work as complete.
7. **F1, F5, F6, F11:** Keep the enforcement, financial-policy and security questions visible and within their established approval gates.
8. **F10:** Measure before considering architecture changes.
9. **F8, F9, F12–F14:** Track as evidence-backed engineering work with appropriate tests and review.

## 10. D-040 handling of this document

This report discusses agent permissions, reviewer roles and governance controls. Under D-040, a change to a document that states what agents are permitted to do must stop for Instinct's decision before merge. Green required checks on the exact head and a verdict naming that same head remain required but are not sufficient by themselves.

Accordingly, this report is proposed on a dedicated branch and must not be merged until Instinct records its D-040 decision and the other applicable exact-head gates are satisfied. This report does not make that decision on Instinct's behalf.

## 11. References checked

- [Entry 037 PR #153](https://github.com/iammohammedashraf/koshari/pull/153) — open PR; its branch and comments were opened during this review. The head SHA cited in D-041 is historical and must be refreshed before action.
- [D-041 PR #154](https://github.com/iammohammedashraf/koshari/pull/154) — merged transcription of the six workstreams.
- [Project Control Room issue #3](https://github.com/iammohammedashraf/koshari/issues/3) — current project hierarchy and review-process record.
- [`decisions.md`](https://github.com/iammohammedashraf/koshari/blob/main/decisions.md) — append-only decision log; D-040 and D-041 were inspected on `main`.
- [Entry 037 branch](https://github.com/iammohammedashraf/koshari/tree/director/entry-037-owner-approved-directions) — originating entry branch.

The independent-review findings summarized above derive from the *Koshari Independent Review Consolidated Report* dated 6 December 2026. Its stated inspection limitations are retained in this disposition.
