# Koshari — Product Strategy and Operating Model Proposal

> **Status: ADOPTED AS OFFICIAL PRODUCT DIRECTION, 6 December 2026**
>
> Author: Director
> Date: 5 December 2026
>
> - The product promise and the four strategic pillars are official product direction (D-031, D-032),
>   ruled by the Director under authority delegated by the Owner, relayed by Mohamed through Telegram
>   on 6 December 2026.
> - The publication limits in section 1 apply.
> - This document changes no product scope, financial or accounting policy, architecture, security
>   posture, repository visibility or licensing, and authorizes no spending.
> - Public-facing material is unchanged.

This document changes no decision, roadmap, feature map, README, public project identity, financial
policy, workflow or repository setting. Where this document and `decisions.md` disagree,
`decisions.md` wins. The roadmap is D-008 and D-025, unchanged; section 2 reads them and does not
replace them.

## 1. Product strategy

### The promise

"Know what is truly yours to spend."

### Positioning

Koshari is an offline-first, EGP-focused financial ledger that explains what is genuinely available
until your next payday.

#### Publication limits

- **Now:** the promise is used internally to judge whether product decisions deliver the intended
  value, and the app's main entry point and the relevant onboarding are designed around it.
- **User-facing headline:** only when the payday-to-payday and safe-to-spend workflows (section 3a)
  work end to end. Until then the headline itself waits.
- **Store listing and public project identity:** only when the app is release-ready.
- **No uniqueness claim** that Koshari is unique or better than other apps until competitor research
  and user validation support it (section 7a).
- **Unchanged public text:** the app headline, store listing, README and other public text are not
  changed by this document.

### The four pillars

**1. Financial truth, the foundation.** The ledger balances. History is traceable. Debts and
instalments are treated correctly. Corrections are compensating reversals, never edits. Nothing is
counted twice.

**2. Payday-to-payday cash flow, the primary user outcome.** The app looks at income, reserves, bills,
loans, debts, instalments, Gam3ya and other supported commitments together, and shows what remains
until the next payday rather than a bare account balance.

**3. Privacy, a constraint across the whole product.** Data stays on the device. There is no network
activity, no analytics and no cloud dependency. It is not a feature and it is never deferred. This is
consistent with the approved architecture and proposes nothing beyond it.

**4. Explainability, a quality standard across the whole product.** A user can inspect how net worth,
commitments, spending and safe-to-spend figures are calculated, down to the entries behind them.

The pillars organise planning and decide whether a workflow is complete and valuable. They are not
four equal feature lists. They do not authorize a new architecture, a scope expansion, a financial
policy change, or a feature built only to fill a pillar (D-032). Whether the combination is
distinctive is still unproven and is handled by section 7a, not by this section.

## 2. Product priorities

The proposed direction below preserves D-025 and does not change it. D-025, the feature inventory,
the roadmap and every sequencing decision stay as approved.

The order is D-025's, read as workflows rather than as features.

1. **Slice 1, accounts and transactions.** F-020 is Done (PR 102, D-030). The remainder is the
   transfer screen on F-022, editing an account, and the reconcile entry point on F-009, to be
   confirmed against D-025's acceptance checks.
2. **F-130, local backup and restore** (PR 104).
3. **Debts and instalments, as two journeys.** Debts F-060 to F-063, then F-064 to F-070 without the
   reminders.
4. **Gam3ya, F-080 to F-083,** under D-014's fee modes.
5. **F-132 legacy import,** with a preview that lists converted, skipped and unsupported records.
6. **Net worth and month at a glance,** including the supported commitments that exist by then.
7. **Budgets and safe-to-spend.**

Held, unchanged: F-041 under D-021, F-127 under D-020, F-131. Not for v1.0: AI chat, bank linking,
cloud sync, voice input, additional currencies.

D-025 puts the Slice 1 remainder before F-130; F-130 started first because F-020 had just landed.
This is recorded, not a reordering.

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

## 3a. When the promise is fulfilled: acceptance criteria

Each criterion is checked in a test on real data and, where a screen is involved, on a supported
Android environment in English and Arabic. No criterion adds a feature. Each belongs to the D-025 step
that delivers its workflow.

- **Slice 1, accounts and transactions.** After any sequence of create account, income, expense,
  transfer, edit and reverse, `Ledger.integrityCheck` passes and every account balance equals the
  fixture figure to the piastre. A correction is a compensating reversal, and no entry is counted
  twice.
- **F-130, backup.** A restore reproduces the complete local dataset exactly in a round trip; an
  invalid or incompatible file fails safely and leaves the live ledger untouched; undo returns the
  replaced ledger. It is not described as safe before these pass (D-025).
- **Debts, instalments, Gam3ya.** Each obligation appears in the model once, a payment reduces what is
  owed by exactly the amount paid, and its effect on net worth and on commitments matches the
  hand-computed fixture.
- **F-132, import.** The preview lists converted, skipped and unsupported records with their financial
  impact, and no unsupported financial record is dropped without an explicit informed choice (D-025).
- **Month at a glance (F-012, F-074).** The figure reconciles to the sum of its listed components. It
  is labelled incomplete while any supported obligation class is not yet in the model, and never
  labelled as available money.
- **Payday-to-payday and safe-to-spend (F-100 surfaced, F-044).** Given accounts, expected income,
  reserves and every supported obligation, the amount shown as available until the next payday equals
  the fixture value to the piastre across an agreed set of scenarios, including a month with a late
  payday, a month with an instalment, and a Gam3ya payout. If any supported obligation class is
  missing, the app shows the figure as incomplete.
- **Explainability, across all of the above.** From any headline figure the user reaches the entries
  behind it in a bounded number of taps, and the listed parts add up exactly to the figure.
- **Privacy, across all of the above, from now.** The build requests no network permission and
  contains no analytics or network library, checked automatically; no restore, backup or import step
  sends data off the device. A failed check blocks the change.

"Fulfilled" means every criterion above passes for the workflows that exist. The user-facing headline
waits on the last two financial rows plus explainability and privacy. The numbers (the scenario set,
the tap bound) are set when each slice is specified, within existing financial policy.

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
| Gemini | Sole independent reviewer and the only mandatory gate, with mandatory exact-head approval |
| CodeRabbit | Onboarded advisory first-pass reviewer. Its findings are evidence for the reviewer and for Instinct, never an approval and never a gate |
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

### 5a. The two written logs are append-only

`decisions.md` and `docs/operational-decisions.md` are append-only. A correction, a clarification, a
supersession or a reference repair is a new appended entry that names the entry it affects, and an
existing entry is never edited in place, renumbered, or given a different status. The two limited
exceptions written into `decisions.md` (a status flip on a superseded decision, and renumbering a
relayed entry to resolve a numbering conflict) stay limited to `decisions.md` and do not extend to the
operational log (O-006).

### 5b. Zero spend

Spending stays at zero unless the Owner approves it. The CodeRabbit trial runs to 15 December 2026 and
free-tier availability is rechecked on 16 December 2026. No step of this plan depends on a paid
feature of any tool: if a tool becomes paid, the work continues without it.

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

## 7a. Competitor research and user validation (separate from engineering)

- **Purpose.** Decide whether the promise is distinctive and whether users value it, which decides
  whether it may become a public claim. It does not decide what gets built; D-025 and the approved
  scope do.
- **Not blocking.** Approved engineering work continues in parallel and is never held for this
  research.
- **Competitor research.** Choose a short list of EGP and Arabic-capable personal finance apps,
  including the app F-132 imports from, and compare what each shows a user about money left until
  payday, how it treats debts, instalments and Gam3ya, whether it works offline, and whether its
  figures are explainable. Use only free, public sources and the apps themselves. Output: a written
  comparison with sources.
- **User validation.** Ask a small group of target users (Egyptian salaried users, Arabic and English
  speakers) to use a real build on a device with sample data, and record whether they can correctly
  state how much they can spend until payday, whether they trust the figure, and whether they
  understand where it comes from. Collect nothing inside the app; notes are kept outside it. The
  sample size and pass thresholds are proposed by Instinct and set by the Director before the first
  session.
- **Cost.** Zero. No paid panels, tools or incentives without a separate approval.
- **Output and gate.** A short report to the Director. Only that report can support moving the
  headline from internal to user-facing, and the uniqueness claim stays off until it supports it. The
  public-adoption decision is the Director's within the D-031 limits; scope, identity or licensing
  changes it implies still go to the Owner.

## 8. Owner decisions that remain open

The positioning and differentiation questions are decided (D-031, D-032) and are removed from this
list. What remains open, and is not decided by this document:

1. Adoption of the communication and operating refinements in section 5, if they are not already
   covered by the existing governance matrix.
2. Public adoption of the headline, which is open until section 7a reports.
