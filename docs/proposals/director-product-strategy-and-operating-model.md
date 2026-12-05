# Koshari — Product Strategy and Operating Model Proposal

> **Status: PROPOSED — PENDING OWNER APPROVAL**
>
> Author: Director
> Date: 5 December 2026
>
> - This document is not an approved product decision.
> - It does not authorize implementation, scope changes, roadmap changes, architecture changes or
>   policy changes.
> - Existing approved decisions remain authoritative.

Nothing here is applied. The pull request that carries this document changes no decision, roadmap,
feature map, README, public project identity, financial policy, workflow or repository setting. Where
this document and `decisions.md` disagree, `decisions.md` wins.

## 1. Product strategy

### The proposed promise

"Know what is truly yours to spend."

### Proposed positioning

Koshari is an offline-first, EGP-focused financial ledger that understands a user's income, accounts
and obligations, and explains how much money is genuinely available until the next payday.

### Four proposed differentiators

**(a) Financial truth.** The ledger balances. History is traceable. Debts and instalments are treated
correctly. Corrections are compensating reversals, never edits. Nothing is counted twice.

**(b) Payday-to-payday cash-flow understanding.** The app looks at income, reserves, bills, loans,
debts, instalments, Gam3ya and other supported commitments together, and shows what remains until the
next payday rather than a bare account balance.

**(c) Genuine privacy.** Data stays on the device. There is no network activity, no analytics and no
cloud dependency. This is consistent with the approved architecture and proposes nothing beyond it.

**(d) Explainability.** A user can inspect how net worth, commitments, spending and safe-to-spend
figures are calculated, down to the entries behind them.

### Uniqueness is a hypothesis

The combination of these four may be uncommon. That is a hypothesis, not an established market fact.
It needs competitor research and real user validation before anyone makes a public claim that Koshari
is unique. Until then, no document, store listing or message should say so.

## 2. Product priorities

The proposed direction below preserves D-025 and does not change it. D-025, the feature inventory,
the roadmap and every sequencing decision stay as approved.

1. Complete the current accounts and transaction slice, with F-020 income and expense entry next.
2. F-130 local backup and restore.
3. Debts and instalments, F-060 to F-069.
4. Gam3ya, F-080 to F-084.
5. F-132 legacy import, with transparent handling of unsupported records.
6. Net worth and month-at-a-glance, including supported commitments.
7. Budgets and safe-to-spend.

### Why summaries must not imply completeness

A summary that omits supported obligations that exist, but are not yet modelled, shows a number that
looks authoritative and is wrong in the user's favour. A figure labelled as available money while
debts, instalments or Gam3ya payments are missing invites the user to spend money that is already
owed. Until the supported obligations are in the model, summaries should not present themselves as
complete.

### Insights

The current Insights implementation should be completed and connected to transaction history before
further reporting expansion is prioritised.

## 3. Financial and product principles

Koshari's defining quality should be trustworthy financial results, not feature quantity. These
restate the direction of existing policy. They do not rewrite it.

- Exact money arithmetic, and EGP only in v1.
- Posted financial history is preserved.
- Liabilities, receivables, instalments and Gam3ya are treated correctly.
- Financial calculations contain no invented assumptions.
- Reports show their denominators and date ranges.
- Backup and restore are reliable before users accumulate meaningful data.
- Safe-to-spend is presented as complete only when every relevant supported obligation is accounted
  for.

## 4. Development and quality direction

Proposed as working direction, not as a rule:

- Complete user journeys are preferred over additional partial features.
- No new workflow automation without a demonstrated need.
- Small, reviewable changes.
- Regression tests, and actual test evidence rather than assertions.
- Exact-head Gemini approval and the established merge gates.
- Complete workflows are validated on actual supported Android environments.
- Functionality is described as implemented, partially implemented, or verified release-ready, and
  these are not blurred.
- No premature production or release claims.

## 5. Operating model

### Responsibilities

| Party | Role |
| --- | --- |
| Instinct | Implementation and engineering execution owner |
| Gemini | Sole independent reviewer, with mandatory exact-head approval |
| GPT | Disclosed advisory review only, under D-002 and D-012. No repository access, code authorship, editing, approval or merge authority |
| Director | Strategic direction within delegated authority, cross-feature coordination, ordinary decisions, risk management and quality-gate enforcement |
| Owner | Product direction and reserved decisions |

### Communication

The aim is fewer Owner interruptions.

1. Routine implementation questions go to Instinct.
2. Instinct escalates operational decisions to the Director.
3. The Director resolves what falls within delegated authority.
4. The Owner receives consolidated, decision-ready escalations, only for genuinely reserved
   decisions.
5. Critical security, privacy, financial-integrity or data-loss risks surface immediately.
6. Silence is never approval for an Owner-reserved decision.

This proposal does not broaden any permission and does not alter the governance matrix.

## 6. What should not be pursued merely for differentiation

AI chat, bank linking, cloud sync, voice input and additional currencies are not proposed for v1.0.
The approved scope and exclusions stand.

## 7. Risks and validation required

- **Competitor overlap.** Differentiation must be validated against competitors, not assumed.
- **Reports before workflows.** Building reports before transaction workflows are complete risks
  reports that cannot be trusted.
- **Incomplete commitments shown as available money.** The most damaging failure for the proposed
  promise.
- **Migration and backup integrity.** Import, backup and restore must preserve data and fail safely.
- **Usability.** Needs validation across Arabic/RTL and English.
- **End-to-end proof.** The complete financial model must be demonstrated in real end-to-end
  scenarios, not only in unit tests.

## 8. Matters for the Owner to consider later

None of these is decided. Each is open.

1. Whether the positioning becomes the central product promise.
2. Whether the differentiation is the right strategic direction.
3. Whether the development and reporting priorities become standing guidance.
4. Whether to adopt the communication and operating refinements.
