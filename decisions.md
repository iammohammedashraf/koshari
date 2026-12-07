# Koshari decisions log

An index of finalized rulings. Append only: a correction or replacement is a new entry that names the entry it supersedes and flips the old one's status to superseded. Specs, designs, visual assets and reports stay in their own documents. Only finalized decisions belong here. This log is not an approval gate.

Numbers belong to the Director's written entries: an entry he writes in `docs/inbox/director.md` takes its number when he writes it, and an entry relayed by Main is numbered around his, never over his. A relayed entry that already carries a number his written entry claims is renumbered to the next free one, and his entries are never renumbered or moved to make room.

Each entry: Decision ID, date, decision and authorized scope, authorizing role, conditions and explicit exclusions, related PR/issue/phase, reference, status (active, superseded, completed). Entries marked backfill were recorded from the builder's notes; where the original message id or authorizing role is not confirmed it says so.

## D-001
- Date: 2026-12-02
- Decision and authorized scope: Phase 1 approved: build per the Phase 0 pack (branch `phase0/pack`, docs 01-08). Package com.instinctappsv8.koshari, Kotlin + Compose, private repo, EGP only, Arabic + English, minSdk 29, local backup only, no app lock.
- Authorizing role: Owner (user)
- Conditions and exclusions: Standing. Spend $0 unless approved.
- Related: Whole Phase 1
- Reference: telegram 46853787
- Status: active

## D-002
- Date: (backfill)
- Decision and authorized scope: Reviewer set: Gemini (AI Studio) is the independent reviewer. GPT is disclosed review-only support, never independent when it authored the code. Claude removed. DeepSeek unavailable.
- Authorizing role: Not confirmed in this log; to be filled from the original messages
- Conditions and exclusions: Standing. No circumvention, no new accounts, no paid services, no credentials uploaded.
- Related: All PRs
- Reference: Control Room issue 3; original message ids to be added
- Status: active
- Amendment note (2026-12-05, Director Entry 023, Owner-approved Option A): GPT's role is formalised as a review-only Engineering Review Partner. Its review covers requirements and design challenges, architecture consistency, financial integrity and ledger invariants, test strategy and regression coverage, migration and backup safety, CI evidence, and delivery and documentation consistency. Review-only is the whole of it: no code authorship, no file editing, no new tools, no repository access, no write permissions, no PR approval, no merging and no administrative authority. Gemini through Google AI Studio remains the sole approved independent reviewer, and its explicit verdict on the exact final PR head remains mandatory. Instinct stays accountable for implementation, quality and test evidence. Where GPT findings are recorded they stay traceable, and whether they were useful is recorded too rather than assumed from volume. Nothing in this note changes financial policy, architecture, permissions or the review process.

## D-003
- Date: (backfill)
- Decision and authorized scope: DeepSeek review waiver while it is unavailable.
- Authorizing role: Not confirmed; to be filled
- Conditions and exclusions: One-time exception.
- Related: Earlier PRs
- Reference: Control Room issue 3
- Status: superseded by D-011 for the future

## D-004
- Date: (backfill)
- Decision and authorized scope: PR 25 one-time merge waiver, and a PR 26 waiver. They do not carry forward.
- Authorizing role: Not confirmed; to be filled
- Conditions and exclusions: One-time exceptions. No carry-over to later PRs.
- Related: PR 25, PR 26
- Reference: Control Room issue 3
- Status: completed

## D-005
- Date: (backfill)
- Decision and authorized scope: Fail-closed read-only recovery preferred (I3). Never fabricate an owner or auto-reverse. Diagnostics carry no sensitive info. Failing the load is allowed.
- Authorizing role: Director
- Conditions and exclusions: Standing.
- Related: Data layer, all loads
- Reference: telegram 55964039
- Status: active

## D-006
- Date: (backfill)
- Decision and authorized scope: Ignored tests are not coverage. The Gam3ya admin-fee schedule is an unresolved policy gap: escalate before any Gam3ya code. No merge with an unresolved financial-correctness blocker.
- Authorizing role: Director
- Conditions and exclusions: Standing. Gam3ya code stays blocked until the policy gap is ruled.
- Related: All PRs; milestone 2.4
- Reference: telegram 55924059
- Status: active

## D-007
- Date: (backfill)
- Decision and authorized scope: Autonomy model. Mandatory escalation only for: financial policy or ledger correctness; architecture outside approved boundaries; scope expansion; security, privacy or credentials; spend; licensing or repo visibility; conflicting critical reviews.
- Authorizing role: Director
- Conditions and exclusions: Standing.
- Related: All work
- Reference: telegram 56091555
- Status: active

## D-008
- Date: 2026-12-04
- Decision and authorized scope: Step 2 sequencing: domain use cases first. Order core-money, core-ledger, data, domain, UI. Scope order: foundational ops, debts and credit, Gam3ya and commitments, budgets and goals, outlook and reports. Incremental reviewable milestones. UI after Step 2 (one ViewModel per screen, immutable state, centralised RTL and numerals).
- Authorizing role: Director
- Conditions and exclusions: Milestone-specific (Step 2). No UI-first detour, no scope expansion. Step 2 is technical and does not rename or reorder the product roadmap.
- Related: Step 2
- Reference: telegram 57734032
- Status: active

## D-009
- Date: 2026-12-04
- Decision and authorized scope: Standing Step 2 Merge Policy: a Step 2 PR may merge with Gemini APPROVE on the exact final commit, CI green on it, disclosed GPT pass recorded if performed, the 10-section report recorded, no unresolved financial-correctness blocker, no unresolved Gemini HIGH or MEDIUM (LOW deferrable with a documented follow-up), any Product Owner decision already resolved. No separate Director approval.
- Authorizing role: Director
- Conditions and exclusions: Standing, Step 2 PRs only.
- Related: Does not authorize scope expansion, financial-policy changes, security exceptions, spending or out-of-boundary architecture.
- Reference: telegram 57786894; issue 3
- Status: active

## D-010
- Date: 2026-12-04
- Decision and authorized scope: Ledger edit dating: an edit reverses the original on its ORIGINAL effective date and posts the replacement on its own date (P-11). Bulk date changes use the same per-event semantics. Category-only bulk edit may proceed independently.
- Authorizing role: Director
- Conditions and exclusions: Standing. No schema change; stored events are not rewritten.
- Related: PR 30 (main 2e7174e); F-027; trash/restore
- Reference: telegram 57858594
- Status: active

## D-011
- Date: 2026-12-04
- Decision and authorized scope: Decisions log approved: finalized rulings only, preserve superseded entries, not an approval gate. Permissions and autonomy: no change. Reviewer rotation: no change. DeepSeek does not return automatically after its suspension ends; it is evaluated then. No model added by default.
- Authorizing role: Director / Board
- Conditions and exclusions: Standing. No broader permissions or new auto-approval authority.
- Related: Process
- Reference: telegram 57994969
- Status: active

## D-012
- Date: 2026-12-04
- Decision and authorized scope: Governance and delegated authority matrix, and the extended decisions.md format (this file's entry fields). Owner holds final authority over product direction, scope expansion, security-risk acceptance, publication, licensing and exceptional permissions. Director reviews proposals, recommends, and exercises delegated approval within established boundaries. Instinct executes approved work autonomously, verifies, and escalates anything outside its authorization. Gemini is the independent reviewer. GPT is an additional, disclosed review-only pass.
- Authorizing role: Owner, on Director proposal
- Conditions and exclusions: Routine research, documentation, approved testing and already-authorized execution need no repeated approvals. Scope expansion, architecture changes, security-sensitive work, new dependencies, paid services, real user data, destructive actions and publication decisions still escalate. No existing permission is expanded. No additional AI model.
- Related: process; decisions.md
- Reference: Director proposal telegram 57999655; Owner approval telegram 58004369
- Status: active
- Amendment note (2026-12-05, Director Entry 023, Owner-approved Option A): the matrix above is unchanged in who holds what authority. GPT is named there as an additional disclosed review-only pass, and Entry 023 sets out what that pass covers: requirements and design challenges, architecture consistency, financial integrity and ledger invariants, test strategy and regression coverage, migration and backup safety, CI evidence, and delivery and documentation consistency. It is advisory review input only. It cannot make or amend product, scope, architecture or financial-policy decisions, cannot approve or merge a PR, cannot edit files or take repository access, and cannot override the Owner, the Director, an approved decision or Instinct's execution accountability. Gemini through Google AI Studio remains the sole approved independent reviewer with a mandatory verdict on the exact final PR head, and CodeRabbit stays outside the approval gate. The escalation list in this entry is unchanged.

## D-013
- Date: (backfill; message id 57714524)
- Decision and authorized scope: PR 26 (data layer 1c) merge approval.
- Authorizing role: Director
- Conditions and exclusions: One-time exception for PR 26. Does not carry forward to later PRs.
- Related: PR 26 (main 9f999d0)
- Reference: telegram 57714524
- Status: completed

## D-014
- Date: 2026-12-04
- Decision and authorized scope: Gam3ya admin-fee model (unblocks Step 2.4): the circle supports BOTH fee modes, per-contribution and at-payout, each as a fixed amount or a percentage. The fee mode is a per-circle setting. The ledger must post exact expense events on the correct dates for whichever mode the circle uses. P-09 option B accounting is unchanged: contributions are never expenses; the admin fee is always an expense.
- Authorizing role: Owner
- Conditions and exclusions: Standing. Both modes and both fixed/percentage variants must be modelled before 2.4 counts as done. If percentage rounding, early cancellation, or member dropout create undecided money semantics during the build, work stops and the point is escalated; no rule is invented locally.
- Related: P-09; F-080; ruling 55924059 (escalation); Step 2.4
- Reference: telegram 58129077
- Packet: DR-001
- Status: active

## D-015
- Date: 2026-12-04
- Decision and authorized scope: Card cycle settings (F-003/F-070). Statement day and due day live on the account row (nullable `statement_day`, `due_day`, 1..31, card and pay-later accounts only), added by one additive migration (schema 6). A cycle change is forward-only: no history is rewritten, so purchases already assigned to a statement stay in that statement. The cycle arithmetic itself is the existing P-13 `CardCycle`.
- Authorizing role: Instinct engineering decision, confirmed to proceed by Main (2026-12-04, 2:45 PM)
- Conditions and exclusions: Limitation: old purchases stay in the statement they were assigned under. If the Director ever wants historical cycle changes, that is a real change (per-period cycle history), not a patch. Minimum payment is NOT built; it awaits a Director ruling and no formula is invented. Available credit against instalments waits for P-05.
- Related: P-13; F-003; F-070; schema 6
- Status: active

## D-016
- Date: 2026-12-04
- Decision and authorized scope: Card minimum payment (DR-002), option 3: no app-defined formula. The user enters the minimum payment exactly as shown on the card issuer's statement. It is stored per statement (account and closing date) and the app never computes, suggests or derives it. Not chosen: option 1 (percentage of the statement total with a floor) and option 2 (fixed amount per card).
- Authorizing role: Owner
- Conditions and exclusions: Standing. Resolves only the clause in D-015 that held minimum payment back; the rest of D-015 is unchanged. Does not change the statement due-month rule, which is open as DR-003.
- Related: F-003; F-070; D-015; DR-002
- Reference: telegram 58591424 (Owner, 2026-12-04 3:35 PM Africa/Cairo)
- Packet: DR-002
- Status: active

## Updates (appended 2026-12-04; earlier entries above are unchanged)
- D-002: reference telegram 56360042, authorizing role Director (Claude removed permanently; DeepSeek waived while suspended).
- D-003: reference telegram 56360042, authorizing role Director.
- D-004: PR 25 one-time waiver is telegram 56386076, authorizing role Director. The PR 26 approval is recorded as D-013.
- D-009: authorizing role Director confirmed (telegram 57786894).


## D-017
- Date: 2026-12-04
- Decision and authorized scope: Card statement due-month and issued-statement stability (DR-003). For each statement, calculate the due date as the first occurrence of the configured due-day strictly after that statement's closing date; clamp configured days 29–31 to the last valid day of the target month. The due date may therefore fall in the closing month or the following month. Apply the calculation to that statement's own closing date. Freeze the issued statement's cycle basis and due date so later changes to a card's statement-day or due-day settings do not alter any already-issued statement. Implement the necessary per-statement cycle snapshot/schema change.
- Authorizing role: Director, under explicit Owner delegation for DR-003 (2026-12-04)
- Conditions and exclusions: Option 3 of DR-003 is selected. No assumed grace period or weekend/holiday date adjustment; retain P-13's stated-date display and weekend/holiday note. This decision extends D-015 only for issued-statement stability; it does not reverse D-015's forward-only treatment of future cycle changes or rewrite historical purchases. Any issuer schedule not representable by statement-day and due-day fields remains a separate escalation.
- Related: DR-003; D-015; P-13; F-003; F-070
- Reference: DR-003 packet; Director inbox Entry 003
- Packet: DR-003
- Status: active

## D-018
- Date: 2026-12-04
- Decision and authorized scope: Card statement issuance trigger (DR-004). A statement whose closing date has passed becomes available as a draft for review and is not issued automatically. The user issues it with an explicit "Issue statement" action after reviewing the statement contents. Issuance is the point at which the statement is frozen, including the applicable cycle basis and due date, consistent with D-017.
- Authorizing role: Director, ruling after the Owner asked for his view before deciding (2026-12-04)
- Conditions and exclusions: No automatic fallback issuance, no inferred approval, no unrequested timeout rule. Passing the closing date makes the statement eligible for review; it does not itself issue or freeze it. Validation before issuance may refuse an internally inconsistent statement; it must never silently alter posted financial events to make the statement pass.
- Related: DR-004; D-017; D-015; P-13; F-003; F-070
- Reference: DR-004 packet; Director inbox Entry 005
- Packet: DR-004
- Status: active
- Transcription note: the Director wrote Entry 005 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.

## D-019
- Date: 2026-12-04
- Decision and authorized scope: Defaults on a fresh install (Director inbox Entry 006). Koshari ships generic defaults, not the Owner's personal setup presented as the standard. The only pre-created account is one cash account, so a new user can record cash transactions immediately. Cards, pay-later records and every other account are created by the user. The category set stays the default starting set and stays editable; nothing here replaces or redesigns it.
- Authorizing role: Director (Entry 006), answering the Owner's clarification request relayed by Main (2026-12-04)
- Conditions and exclusions: No prepopulated personal or bank-specific accounts such as CIB, in shipped defaults or in any first-run path. Sample data in tests and renders may use CIB and Visa as examples, but nothing shipped may present them as standard. Cards and other user-defined financial items are user-configurable records, never fixed assumptions about the user's setup. Categories are not treated as immutable system definitions.
- Related: F-001; F-003; F-004; F-041; D-015
- Reference: Director inbox Entry 006
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 006 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.

## D-020
- Date: 2026-12-04
- Decision and authorized scope: Accounts screen navigation before F-127 (Director inbox Entry 007). The two-item Accounts / Statements bottom bar stays as a temporary placeholder until F-127, so Statements is reachable from the Accounts area. The full customisable navigation system is not built now.
- Authorizing role: Director (Entry 007), answering Main's navigation question (2026-12-04)
- Conditions and exclusions: Both destinations stay functional and reachable. The bar stays limited to Accounts and Statements. No parallel permanent navigation architecture and no broader customisation ahead of F-127. When F-127 is built the placeholder is replaced or absorbed into it, and it must not constrain F-127's design or become a second permanent navigation mechanism.
- Related: F-127; D-019; F-001
- Reference: Director inbox Entry 007
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 007 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.

## D-021
- Date: 2026-12-04
- Decision and authorized scope: Default category set (Director inbox Entry 008). Defer the category-set decision. Do not define, add, remove or redesign a default category set at this stage, and do not treat the current absence of a seeded set as a reason to invent one or to expand scope ahead of need. Entry 006 was about categories being customisable and the Owner's personal preferences not becoming universal defaults; it was not an instruction to build or remove a category pack.
- Authorizing role: Director (Entry 008), answering Main's question on the category gaps (2026-12-04)
- Conditions and exclusions: The current state is left unchanged, which is no seeded category set. This does not decide whether F-041 or a category pack must ship in 1.0; that stays open and is revisited only when the category requirements and release scope make it necessary. No rename, reorder or delete screen exists yet, so category customisation remains an open item rather than being silently dropped.
- Related: F-041; F-040; D-019; D-020
- Reference: Director inbox Entry 008
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 008 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.

## D-022
- Date: 2026-12-04
- Decision and authorized scope: Review route for PR 54 under D-009 (Director inbox Entry 009). Do not merge PR 54 without an explicit approval on the exact head that D-009 requires. A blank response is no verdict: neither approval nor rejection. After two blank responses from Gemini through AI Studio in fresh chats, that route is treated as unavailable or failing for this attempt and is not retried as the only path. A different independent reviewer may be used only if the reviewer and its route are permitted by the already-approved review process, and its verdict must inspect the exact head adceafb and be explicit, attributable and recordable.
- Authorizing role: Director (Entry 009), answering Main's question on the reviewer route (2026-12-04)
- Conditions and exclusions: Do not lower the review standard. Silence, a timeout, an empty response or a partial review is never approval. The head must be verified as still adceafb before any verdict is relied on or a merge happens; if it has changed, the approval must be obtained for the new exact head. If no eligible alternative reviewer can give a valid verdict, the PR stays unmerged and the review-route blocker is reported rather than bypassing D-009. The head must not change while a review is pending.
- Related: D-009; D-010; PR 54
- Reference: Director inbox Entry 009
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 009 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.

## D-023
- Date: 2026-12-04
- Decision and authorized scope: Credit-card account hierarchy (Director inbox Entry 010). A credit card stays its own top-level, balance-bearing liability account. It is not a child account under a bank account, and no general parent field or bank-child hierarchy is added on the basis of this question. The existing distinctions stand: F-002's debit card is a view of its linked bank account rather than a separate balance, F-003 models a credit card as an account with its own liability balance, and F-004/F-033's parent link is feature-specific grouping for pay-later accounts, not a universal hierarchy. The six flat account types are retained and each credit card is created as its own top-level account with its own limit, statement day, due day and balance.
- Authorizing role: Director (Entry 010), answering Main's question on the card and bank account model (2026-12-04)
- Conditions and exclusions: Issuer association and repayment source are not ownership or containment, so neither justifies making a card a child of a bank account. If a later approved requirement needs issuer metadata or a preferred repayment/source-account link, that relationship must be modelled explicitly and separately, must not create a second copy of balances, and must not alter the credit-card liability model. Recorded as an allowance for later, not work to do now. This ruling answers the replacement question about credit-card versus bank account types and supersedes the earlier, broader question about whether a card should be added under a bank account.
- Related: F-001; F-002; F-003; F-004; F-033; D-019; D-021
- Reference: Director inbox Entry 010
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 010 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.

## D-024
- Date: 2026-12-04
- Decision and authorized scope: Final Gemini review attempt and the PR 54 rebase boundary (Director inbox Entry 011). Follow the Owner's instruction: one final, carefully prepared attempt to obtain Gemini's review through AI Studio, with no substitute reviewer appointed. The approved process names Gemini as the only eligible independent reviewer under D-002 and D-012; that standing restriction, not this entry, is what excludes any other reviewing service. The attempt must produce explicit, attributable verdicts for each PR separately, against the exact heads being reviewed: PR 54 at adceafbdc152dd04d793e4c0ecbc2b030d1b85d2 and PR 55 at d2d5234b7cc9f4d0e6ec63831a08000aa23b2e34, with each head confirmed immediately before submission and a reasoned verdict tied to that exact SHA.
- Authorizing role: Director (Entry 011), answering Main's question on the reviewer route and the rebase (2026-12-04)
- Conditions and exclusions: A blank, malformed, incomplete or unattributable response is still no verdict. This is one final attempt, not an open-ended retry loop. If Gemini again returns no valid verdict for either PR, both stay blocked and unmerged: approval of one is not approval of the other, and no other reviewer may be used unless the Owner explicitly changes the approved review process; the route failure is reported to the Owner as a process blocker. PR 54 must not be rebased before this attempt, so the restored head stays stable; the PR 53 files in its diff are a known diff-hygiene issue, not permission to change the review target. If a valid verdict arrives and the PR still needs rebasing to drop already-merged PR 53 changes, stop before rebasing or merging and bring it back for an explicit decision; any authorized rebase preserves the backup branch, avoids unrelated scope changes, and needs a fresh verdict on the resulting exact head before merge.
- Related: D-002; D-009; D-022; PR 54; PR 55
- Reference: Director inbox Entry 011
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 011 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry.


- Correction note (2026-12-04, Director Entry 015): this entry was first written with a CodeRabbit-specific clause reading "The approved process names Gemini as the only eligible independent reviewer, and CodeRabbit references in old test names do not authorize it." Entry 015 records that the exclusion follows from the standing reviewer restrictions in D-002 and D-012, and that D-024 records the final Gemini attempt and the PR 54 rebase boundary, so the clause now points at those standing restrictions instead of standing as an exclusion of its own. Nothing else in this entry changed.

## D-025
- Date: 2026-12-04
- Decision and authorized scope: Sequencing data protection, commitments and the month-at-a-glance view (Director inbox Entry 012). The queued slices are not an indivisible pair, and the full Month at a Glance is not built immediately after the account slice. The order is: (1) finish Slice 1 - accounts list, add account, expense, income, transfer, edit account - with its acceptance checks; (2) Trust the Data part A, F-130 local in-app backup and restore, built and verified now, before users accumulate meaningful data; (3) debts and instalments, F-060 to F-069; (4) Gam3ya, F-080 to F-084, under D-014's fee modes, escalating any still-undefined money semantics rather than inventing them; (5) Trust the Data part B, F-132 Expensy import with migration preview; (6) the month at a glance, F-012, F-074 and F-126; (7) budgets and safe-to-spend, F-042 and F-044.
- Authorizing role: Director (Entry 012), ruling on the sequence between data protection, commitments and the summary view (2026-12-04). Main confirmed the entry the same evening with two constraints that are part of this record, not commentary on it.
- Conditions and exclusions: Trust the Data splits at its natural boundary. F-130 backup and restore is delivered early, immediately after Slice 1 and before the commitment work, and its restore must be validated, fail safely on invalid or incompatible files, preserve the complete local dataset, and not be described as safe until round-trip and failure-path tests pass. F-132 Expensy import is deferred until the target feature model can actually preserve the records it converts: the current importer converts accounts, categories and transactions only, and loans, Gam3ya, budgets and other tables are preview-only, so it must not be presented as a complete migration and must never silently discard unsupported financial records; its preview must enumerate converted, skipped and unsupported records and their financial impact, block or require an explicit informed choice where completeness cannot be guaranteed, preserve the source file and never mutate the source backup. The month summary is built only after its underlying commitment sources exist, and it comes after Gam3ya and after the import; building it earlier would either omit real obligations or force throwaway placeholder logic, and its 7/45-day commitments must include supported debts, instalments and Gam3ya obligations. Any interim balance summary stays clearly limited to what is actually represented and must not imply it is a complete spending allowance. None of these displaces another: the data-protection work and the month summary are not to be displaced by budgets and safe-to-spend, and the debt and Gam3ya work between the two parts of Trust the Data is a prerequisite, not a replacement. Keep each part small and independently reviewable, with backup/restore round-trip, corruption and incompatibility, and import reconciliation and unsupported-record regression coverage; preserve audit history, apply the existing compensating-reversal rules, and let import never silently overwrite or delete posted events. This ruling does not change approved product scope or financial policy, and it follows the Step 2 order in D-008.
- Related: D-008; D-014; F-012; F-042; F-044; F-060; F-069; F-074; F-080; F-084; F-126; F-130; F-132
- Reference: Director inbox Entry 012
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 012 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry. The two sequencing constraints in the conditions above were restated by Main when confirming the entry, and are recorded here because they are the part a later reader would otherwise get wrong.

## D-026
- Date: 2026-12-04
- Decision and authorized scope: Arabic-Indic numerals in Arabic money formatting (Director inbox Entry 013). Arabic-locale displayed monetary amounts render their digits in the Arabic-Indic set ٠١٢٣٤٥٦٧٨٩ (U+0660-U+0669), fractional digits included, while keeping the existing currency wording and grouping/decimal conventions unless a separate formatting defect is identified. English-locale output is unchanged. The shaping is applied in the shared locale-aware display formatter, not through screen-specific replacements.
- Authorizing role: Director (Entry 013), appended to docs/inbox/director.md on 2026-12-04 and read there by Instinct before any work was done on it.
- Conditions and exclusions: Stored numeric values and calculations stay locale-neutral and canonical; no persisted amount or arithmetic value is converted into a digit string. Parsing and manual entry accept both Western digits (0123456789) and Arabic-Indic digits (٠١٢٣٤٥٦٧٨٩) and normalise input to the canonical numeric representation before validation or calculation. The scope is displayed monetary amounts in the currency-formatting work already merged; it does not extend to a global redesign of every number, date, identifier, account number or keyboard/input field, which can be handled later if the localization requirements call for it. Regression tests are required for all ten digit mappings, decimal and fractional amounts, grouped amounts, negative values where supported, Arabic output, unchanged English output, and successful parsing of both digit sets, with the existing currency-symbol and wording tests preserved. This is a presentation-layer change only: no schema migration, no financial-policy change and no alteration of transaction history.
- Related: D-002; D-009; D-012; D-025; F-001; PR 61; PR 63
- Reference: Director inbox Entry 013
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 013 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry. Entry 015 confirmed the input half of the same ruling and states that the malformed-grouping correction it orders needs no new D number, so that correction is recorded in the PR 64 change record and its tests rather than here.

## D-029
- Date: 2026-12-05
- Decision and authorized scope: F-020 status (Owner availability pause). F-020 (income and expense entry with date, note, category and account) is under a temporary pause pending Owner availability. It is not a product-scope hold, it is not a feature rejected from 1.0, and it has not been removed from the approved scope. Work on F-020 and on anything that depends on it does not start until the pause ends.
- Authorizing role: Director, ruling after the Owner answered the Director directly (2026-12-05); the ruling was relayed to Instinct by Main.
- Conditions and exclusions: Do not start F-020 or any work that depends on it yet. The exit condition is explicit and needs no further question: the pause ends when the Owner confirms he has finished his own work and is ready for work to continue, and nobody needs to ask him again in the meantime. Once it ends, the approved scope and sequencing stand exactly as they are - D-008's Step 2 order and D-025's ordered slices, which put expense and income entry in Slice 1 - and F-020 remains in Koshari 1.0 as the next vertical slice, per the Phase 0 feature inventory (F-020 class IN) and the feature map. The reason recorded is the Owner's own recollection that he asked for actions to be held until he had finished his own work and could respond; he is not certain that this was the original instruction, so the reason is recorded as his recollection and must not be read as a recovered written decision. No document in this repository recorded an F-020 hold before this entry: decisions.md, docs/inbox/director.md, the Phase 0 pack, docs/feature-map.md and every other governance file were searched on 2026-12-05 and none of them attributed a hold on F-020 to anyone. This entry is the record, and it exists because the Director asked for one after that search.
- Related: F-020; F-021; F-029; F-030; F-108; D-007; D-008; D-025
- Reference: relayed by Main to Instinct on 2026-12-05, after the Owner answered the Director directly; no inbox entry and no decision packet
- Packet: none (ruling issued in conversation, no packet opened)
- Status: active
- Transcription note: the Director did not write this ruling in docs/inbox/director.md, and no packet carries it, so this entry was transcribed by Instinct from Main's relay of the Director's ruling. It names that source rather than implying a document that does not exist. The classification, the exit condition and the "reason is his recollection" caveat are the Director's; the note that no prior written record existed is Instinct's search result, added because it is the fact that made this entry necessary.

## D-030
- Date: 2026-12-05
- Decision and authorized scope: Basic category creation from transaction entry (F-020). Authorised: a user may create a basic category from inside F-020's entry form, so a new user who has no categories can still record an expense or an income. The category selector shows only the existing categories that match the current transaction type. A clear "Create category" action inside the selector opens a minimal inline form: a name, and the kind preselected from the transaction type. The category is saved through the existing AddCategory use case, and the transaction form returns with every existing value preserved and the new category selected. On a fresh install the empty state explains that the user has to create a category before recording this transaction.
- Authorizing role: Director, ruling on the question Instinct raised through Main on 2026-12-05, after the Owner confirmed that work had resumed.
- Conditions and exclusions: AddCategory's default countsAsSpending is not to be relied on. It must be passed explicitly: true for EXPENSE and false for INCOME. The ledger's own category-kind validation stays authoritative, so an income category is never accepted for an expense, or the reverse. A category created and then abandoned by cancelling the transaction is kept, because a category is configuration, not a posted event. This ruling does not lift F-041 and does not reverse D-021. Authorised is user-initiated basic category creation from F-020 only. Not authorised: default or subcategory seeding, an automatic Uncategorized category, a category-management screen, trees or parent relationships or subcategory editing, colours, icons, ordering, renaming or deletion, and any redesign of the category system.
- Related: F-020; F-021; F-040; F-041; D-019; D-021; D-025
- Reference: relayed by Main to Instinct on 2026-12-05; no inbox entry and no decision packet
- Packet: none (ruling issued in conversation, no packet opened)
- Status: active
- Transcription note: the Director did not write this ruling in docs/inbox/director.md and no packet carries it, so this entry was transcribed by Instinct from Main's relay of the Director's ruling. The constraints above are his, recorded here rather than only paraphrased into the pull request that implements them.


## D-031
- Date: 2026-12-06
- Decision and authorized scope: Product promise and positioning adopted as official product direction (Director strategic ruling, delegated by the Owner). The promise is "Know what is truly yours to spend." The descriptor is: "An offline-first, EGP-focused personal finance ledger that explains what is genuinely available until your next payday." It is the official direction that defines what is being built, and it is recorded in the authoritative planning documents, including docs/proposals/director-product-strategy-and-operating-model.md.
- Authorizing role: Director, under authority delegated by the Owner (Mohamed), relayed by Mohamed through Telegram on 6 December 2026. This ruling revises and replaces an earlier message the same night that said not to adopt the promise yet; the Director stated that the later ruling is the one to act on.
- Conditions and exclusions: Publication limits. Internal use is allowed now. The app's main entry point and the relevant onboarding experience are designed around the promise now, while the user-facing headline itself waits on the payday-to-payday and safe-to-spend workflows working end to end. A store listing and the public project identity change only when the app is release-ready. No claim that Koshari is unique or better than other apps is made until competitor research and user validation support it. Nothing public changes under this entry: no app headline, store listing, README, public project identity or other public-facing text. No change to product scope, financial or accounting policy, architecture, security posture, repository visibility or licensing, or spending. D-025, D-021 and D-020 are unchanged.
- Related: D-025; D-032; F-100; F-044; F-012
- Reference: Director ruling, relayed by Mohamed through Telegram on 6 December 2026 (messages 65775705 and 65775709); no inbox entry and no decision packet
- Packet: none (ruling issued in conversation, no packet opened)
- Status: active
- Transcription note: the Director gave no decision numbers, so D-031 and D-032 were assigned as next-free after D-030 by Instinct. The ruling was relayed, not written in docs/inbox/director.md. Rationale as the Director gave it: the promise defines what is being built; validation decides whether it is distinctive and whether users value it, so the two are kept apart and the public claim waits for the second.

## D-032
- Date: 2026-12-06
- Decision and authorized scope: Four strategic pillars adopted for product planning and prioritisation (Director strategic ruling, delegated by the Owner). They have distinct roles and are not four equal feature buckets. (1) Financial truth is the foundation: balances, obligations, receivables, debt, instalments and transaction history represent what the user actually owns and owes. (2) Payday-to-payday cash flow is the primary user outcome: the user understands commitments, reserves, expected income and what is genuinely available until the next payday. (3) Privacy is a product-wide constraint: offline-first operation, data minimisation and protection of financial information apply throughout and are never postponed as a feature. (4) Explainability is a product-wide quality standard: the user can see where balances and calculations come from, why money is or is not available, and how an event changes their position. The pillars are used to organise planning, judge whether a workflow is complete and valuable, and settle priority inside approved scope. Measurable acceptance criteria and a separate research plan are in the proposal document.
- Authorizing role: Director, under authority delegated by the Owner (Mohamed), relayed by Mohamed through Telegram on 6 December 2026.
- Conditions and exclusions: The pillars do not authorize a new architecture, a scope expansion, a new feature added only to fill a pillar, or a change to any approved financial policy. They do not reorder D-025. Execution requirement: planning prioritises complete end-to-end workflows that deliver the promise over maximising the number of partially implemented features. Competitor research and user validation are planned separately and do not delay already-approved engineering work. Public messaging stays unchanged (see D-031).
- Related: D-031; D-025; D-021; D-020; F-041 (still held); F-127 (still held)
- Reference: Director ruling, relayed by Mohamed through Telegram on 6 December 2026 (messages 65775705 and 65775709)
- Packet: none (ruling issued in conversation, no packet opened)
- Status: active
- Transcription note: numbers assigned as next-free after D-030 because none were supplied. Relayed by Mohamed through Telegram on 6 December 2026, not written in docs/inbox/director.md. Rationale as given: the four qualities are what the promise rests on, and giving each a different role keeps them from turning into four isolated feature lists.

## D-033
- Date: 2026-12-04
- Decision and authorized scope: Gemini model availability within the approved AI Studio review route (Director inbox Entry 014). A different Gemini model may be used through the same approved Google AI Studio route when the preferred model is rate-limited; the work does not have to wait solely for the Gemini 3.8 Flash daily quota reset. The approved process names Gemini via AI Studio as the independent reviewer and does not restrict that reviewer to Gemini 3.8 Flash specifically, so selecting another Gemini model inside AI Studio keeps the named reviewer family and the approved route. It does not authorize a different provider, a non-Gemini model, a substitute human or a substitute service.
- Authorizing role: Director (Entry 014), appended to docs/inbox/director.md on 2026-12-04 and read there by Instinct.
- Conditions and exclusions: Another Gemini model may be used only if it is actually available within the same AI Studio account and route and can perform the full independent review, and the exact model name and version used must be recorded with the verdict. The review may not be weakened or shortened because the preferred model is rate-limited: the full relevant diff, the approved review instructions and an explicit approve-or-request-changes verdict with findings are required. The PR's exact final head must be verified and recorded immediately before submission, a short SHA is not a review target when a further change moves the head, and the verdict must be explicit, attributable to the model used, reasoned and tied to that exact full SHA. A blank, partial, malformed or generic response is not a verdict, and if no suitable Gemini model is available or it also fails to return a valid verdict the PR is held until the quota resets or the Owner explicitly changes the approved review process. A valid verdict for one PR applies only to that PR and that exact head. This is an interpretation of the existing reviewer identity and route, not an amendment to the approved review process, and it does not authorize a merge by itself; all other merge gates remain in force. Director Entry 015, appended after this ruling, states in its own text that it does not amend D-002, D-009, D-012 or D-024 and does not authorize another AI model in the review gate; that is a statement about Entry 015's scope and it does not revoke or narrow this ruling.
- Related: D-002; D-009; D-012; D-024; PR 62; PR 63; PR 64; PR 65; PR 66
- Reference: Director inbox Entry 014
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 014 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry. It was relayed as D-027 and renumbered to D-033 to resolve a numbering conflict against a log that had moved past it, which is the renumbering exception decisions.md allows for exactly this case; nothing else in the text changed.
## D-034
- Date: 2026-12-04
- Decision and authorized scope: Database-enforced unique identity for the opening-balance system category (Director inbox Entry 016). The invariant is that at most one canonical opening-balance category exists in a database, even under concurrent submissions, and it is enforced by the database, not by an in-memory or DAO-only lock. The system-owned opening-balance category gets a stable machine identity, for example a nullable `system_key` holding `opening_balance`, with a database unique index on that identity. The localized display name is not the unique key, and no broad uniqueness constraint is placed on category display names, kinds, or parent-and-name combinations, because users may legitimately hold categories with the same visible name. This is an authorized, narrowly scoped persistence correction to existing account-creation behavior, not a new product feature and not a change to financial policy; it does require an additive schema migration.
- Authorizing role: Director (Entry 016), appended to docs/inbox/director.md on 2026-12-04 and read there by Instinct before any migration work was started.
- Conditions and exclusions: The create path must attempt to establish the system identity atomically, and on a uniqueness conflict it re-reads and uses the canonical row rather than surfacing a duplicate-category failure to the user or creating a second row. Deterministic canonical selection is kept for any pre-existing duplicates: the canonical row is the lowest stable id, consistent with the current implementation, and how category rows are identified in every supported locale and how references are stored must be inspected before the migration is written. The migration is additive and data-preserving: no duplicate category row is deleted, no ledger history is rewritten, no category reference is silently reassigned and no existing category is dropped. If historical duplicate rows exist they are retained with their references, the system identity is assigned only to the deterministic canonical row, and the other rows are left intact and unmarked. If the canonical row cannot be identified safely the migration must stop and report the ambiguity rather than choose a row to make it pass; a migration that succeeds by guessing is worse than one that halts. The Room entity, exported schema, database version, migration chain and migration tests are updated together, with upgrade tests from every supported prior schema including a fixture containing duplicate legacy opening-balance category rows, verifying that all rows and ledger references survive, that exactly one canonical system identity exists, and that subsequent concurrent first submissions converge on that row. A concurrency regression test must prove that two overlapping first submissions cannot create two canonical system categories, and the existing atomic account and opening-event write guarantees and their refusal tests are retained. PR 66 does not merge until the migration, schema validation, data-preservation tests, concurrency test, CI and the required Gemini verdict on the exact final head all pass; the branch head and its green test count are not by themselves proof that the residual race is fixed.
- Related: D-002; D-009; D-012; D-024; D-033; F-001; F-002; PR 57; PR 66
- Reference: Director inbox Entry 016
- Packet: none (ruling issued in the Director's inbox, no packet opened)
- Status: active
- Transcription note: the Director wrote Entry 016 in docs/inbox/director.md and stated he changed nothing else, so this entry was transcribed by Instinct from that entry. It was relayed as D-028 and renumbered to D-034 to resolve a numbering conflict against a log that had moved past it, which is the renumbering exception decisions.md allows for exactly this case; nothing else in the text changed.

## D-035
- Date: 2026-12-06
- Decision and authorized scope: CodeRabbit's findings are triaged on every pull request, in this order (Director's direction). (1) A CodeRabbit review is requested by hand on every substantive pull request with `@coderabbitai review`, because the repository's star count does not meet the threshold for automatic public-repository reviews. (2) CodeRabbit runs before the final review package goes to Gemini. (3) Every finding it raises is verified against the actual implementation and classified accepted, rejected, deferred or superseded, with the evidence and the reason for that classification. (4) Valid material findings are fixed, and another CodeRabbit review is requested against the updated head. (5) The final CodeRabbit disposition and the exact reviewed head SHA are recorded on the pull request. (6) Gemini stays the sole mandatory independent reviewer, with the exact-head approval and the green required checks unchanged. CodeRabbit remains the first-pass engineering review partner that docs/governance/coderabbit-review-partner.md records: advisory, outside the merge gate, and given no authority by this entry.
- Authorizing role: Director, direction given on 6 December 2026 and relayed by Mohamed through Telegram. The Owner approved the requirement to triage every finding, with its reason recorded, at 07:12 the same morning; this direction sets out the order the triage is carried out in.
- Conditions and exclusions: The role is unchanged: no added permissions, no autofix or code-writing, no paid products or usage-based reviews, no approval or merge authority, and no authority change based on review volume. The ten-substantive-pull-request evaluation in the role document continues and does not extend that authority. A finding is not left untriaged: it is classified accepted, rejected, deferred or superseded, and the evidence and the reason for that classification are recorded on the pull request. Accepted means the finding was valid and is intended to be fixed in the pull request it was raised on, or, where it was raised on a pull request that has already merged, in the pull request that carries the fix, with the fix recorded as done once it is on the head that was reviewed. Rejected means it was not a defect, or not applicable here, and the reason says why. Deferred means it is a real finding left for separate work, and the reason names what it waits on and where that work is tracked. Superseded means the code or the decision the finding was about was replaced by a later change, and the reason names that change and the head or entry that replaced it. The disposition record carries, for each finding, the source tool and its original severity, the exact head and the file or location, the scenario and the evidence that separates a confirmed defect from a speculative risk, the disposition and its reason, the fix and regression test where it was accepted, and what verified the resolution and against which head. A thread going out of date is not evidence that its finding was fixed: the finding is re-checked against the current implementation, and if it still stands it stays open in the work plan or in a linked follow-up with an explicit risk statement. A credible unresolved risk to financial correctness, transaction history, data recovery, privacy or security pauses the affected merge or work and is escalated through the existing authority rules, and Gemini's approval does not erase a valid finding. Apart from that pause, the triage adds no merge condition of its own and leaves the merge gate exactly as it stands: the required checks on the exact head and Gemini's verdict on that same head, plus, for a Step 2 pull request only, D-009's additional Step 2 conditions, which are the ten-section report recorded, no unresolved financial-correctness blocker, no unresolved Gemini HIGH or MEDIUM with a LOW deferrable only on a documented follow-up, any Product Owner decision resolved, and a disclosed GPT pass recorded if one was performed. Other pull requests keep the general gate, as Director Entry 015 and D-015 require. A fix moves the head, so the CodeRabbit review against the updated head comes before the Gemini verdict is taken on that same head, and a verdict taken earlier is evidence for the head it names and for nothing else. Gemini's explicit verdict on the exact final head remains the only mandatory independent approval (D-002, D-009, D-012) and the required checks on that same head stay required. No change to CodeRabbit's installation, repository selection, permissions, plan or spending (O-004), and no change to financial policy, product scope, architecture, security posture, repository visibility or licensing. The direction applies to every pull request from this entry onward, and it applies to current work rather than only to future pull requests: material findings already raised, including those on pull requests that have merged, are re-checked against the current implementation and dispositioned the same way.
- Related: D-002; D-009; D-012; D-015; O-004; docs/governance/review-procedure.md; docs/governance/coderabbit-review-partner.md
- Reference: relayed by Mohamed through Telegram on 6 December 2026, in two parts, the second at 07:40; the revised direction is recorded in the Koshari Project Control Room, issue 3, comment 7452351193. No inbox entry and no decision packet. The Owner's approval of the requirement the same morning is telegram 66574600 and 66574972.
- Packet: none (direction given in conversation, no packet opened)
- Status: active
- Transcription note: the Director did not write this direction in docs/inbox/director.md and no packet carries it, so this entry was transcribed by Instinct from the relay of it, and it names that source rather than implying a document that does not exist. The message ids above belong to the Owner's approval of the requirement at 07:12, not to the relay of this direction, which arrived without an id Instinct holds. The Owner's approval put the dispositions as fixed or dismissed with a stated reason; the direction classifies a finding as accepted, rejected or deferred, and superseded was added at 07:40, each with its evidence and reason, and the later wording is recorded here as given. An earlier draft of this entry said the direction does not reopen pull requests that have already merged; that was wrong and it was removed before the entry merged, because the Director's section 6 applies the model to current work and requires the material findings from earlier pull requests to be revisited against the current implementation. An earlier draft of this entry also said that an untriaged finding leaves the pull request not ready to merge; that sentence was removed before this entry merged, because Director Entry 015 of 2026-12-04 says CodeRabbit's findings are not to be made a merge blocker and neither the Owner's approval nor the direction asked for one. The duty to classify each finding with its evidence and reason recorded is unchanged, and the classes now carry a defined outcome each. A fourth disposition, superseded, the record fields listed in the conditions, and the pause on a credible unresolved risk in the classes the conditions name were added when the Director revised the direction at 07:40 the same morning. The direction sets no severity threshold for that pause: it says critical and high-impact findings must receive explicit attention before merge, and that a credible unresolved risk to financial correctness, transaction history, data recovery, privacy or security pauses the merge, so the entry carries the classes and not a threshold.

## D-038
- Date: 2026-12-06
- Decision and authorized scope: Ratification of D-018's authority, and nothing else. D-018 recorded the card statement issuance trigger as the Director's ruling given after the Owner asked for his view before deciding, which left it open to read as the Director's own policy awaiting the Owner. The Owner has since delegated this specific decision to the Director, and the Director exercised that delegation and selected Option 1: a statement whose closing date has passed becomes a clearly labelled draft for review, the user deliberately presses "Issue statement" to issue it, and issuance is the point at which the cycle basis and due date freeze under D-017. There is no automatic issuance, no background freeze, no inferred approval, no automatic fallback and no timeout-based issuance. Validation may refuse an internally inconsistent statement and must not silently alter posted financial events to make issuance succeed. The screen must make the unissued state unmistakable. This entry records that delegation and that selection as the authority behind D-018's behaviour; the behaviour itself is unchanged.
- Authorizing role: Owner, by an explicit and limited delegation of this one decision to the Director, recorded in the Koshari Project Control Room, issue 3, comment 7452797903, reaffirmed in comment 7452935955 and consolidated in comment 7455308945. The Director exercised the delegation and selected Option 1 in comment 7452797903.
- Conditions and exclusions: Documentation only. D-018, Director Entry 005 and DR-004 are preserved unchanged and are not rewritten: this entry is append-only and corrects the authority provenance without touching the history or the selected behaviour. The delegation covers D-018 and creates no standing authority over any other Owner-reserved product, financial-policy or repository decision. No application code is changed or authorised by this entry. One implementation discrepancy was verified after this entry was first written, and it is recorded here rather than fixed here: `IssueStatement` (domain/UseCases.kt:649) requires only that the closing date is not after today, so a card whose closing date is today can be issued, while D-018 and this entry require the closing date to have passed. `CardStatementScreen` chooses the closing date with `CardCycle.closingOnOrBefore(today, statementDay)`, which on the closing day itself returns that day, and the statement's owed-at-closing figure is computed when it is issued, so a statement issued on its closing date can freeze before that day's later entries exist. The rest of what this entry claimed was verified and still holds: `IssueStatement` is the only path that issues a statement, it refuses a second issuance rather than rewriting a frozen row, it freezes the cycle basis and due date, the screen offers the issue action only while the statement is unissued, and no background, scheduled or timeout path issues one. No code is changed by this entry or by the pull request that carries it: the discrepancy is recorded, it is filed as issue #125, and whether the rule tightens to refuse same-day issuance or the wording moves to on or after the closing date is a decision above Instinct's authority, taken before any fix is proposed.
- Related: D-017; D-018; D-015; P-13; F-003; F-070; DR-004
- Reference: Koshari Project Control Room, issue 3, comments 7452797903, 7452935955 and 7455308945. No inbox entry and no decision packet.
- Packet: none (ruling issued in the Control Room, no packet opened)
- Status: active
- Transcription note: the Director did not write this in docs/inbox/director.md and no packet carries it, so this entry was transcribed by Instinct from those comments and names them as the source rather than implying a document that does not exist. It records authority claimed and exercised in that record; it does not itself create that authority. The Owner confirmed the delegation himself: asked directly whether the D-018 delegation to the Director was his, he answered to proceed, in Telegram on 6 December 2026, message 67382914. That confirmation sits alongside the three Control Room comments above, so the delegation is confirmed by the Owner and this entry does not rest on the Control Room record alone. The decision ID is the next available one: D-036 is the CodeRabbit accountability entry in PR 123 and D-037 is the category ruling staged on its own branch, so this takes D-038 and says so rather than displacing either.
## D-036
- Date: 2026-12-06
- Decision and authorized scope: CodeRabbit stays the advisory first-pass review partner D-035 records, and this entry sets what happens to its findings once the pull request they were raised on has merged (Director's ruling). (1) Open pull requests keep D-035 exactly as written: every finding verified against the actual implementation and classified accepted, rejected, deferred or superseded with the evidence and reason recorded on the pull request before Gemini sees the final head, accepted material findings fixed with regression coverage on that pull request, a fresh CodeRabbit review on the updated head, and the disposition and the exact reviewed head SHA recorded there. A stale or outdated thread is not evidence of resolution, and a severity label is a triage signal rather than proof the finding is valid. (2) A finding on code that has already merged is verified and dispositioned within one business day of being raised or surfaced. (3) Every accepted or deferred finding gets a named accountable owner, a linked follow-up issue or pull request, an explicit target implementation slot and a target date. (4) Material accepted findings take the earliest suitable engineering slot. (5) A deferred finding states its blocker, its residual risk and the date or condition for reconsideration. (6) No finding may sit in an unowned or undated backlog. (7) The disposition record must let a reader see what was found, what was verified, what was fixed, what remains, who owns it and when it is scheduled, without asking. (8) A credible unresolved risk to financial correctness, transaction history, data recovery, privacy or security still pauses the affected work and escalates under the existing authority rules, and the one-business-day clock does not license working through such a risk.
- Authorizing role: Director, ruling given in the Koshari Project Control Room, issue 3, comment 7453972980, authored by r4xvii, 6 December 2026, and relayed by Mohamed the same morning.
- Conditions and exclusions: CodeRabbit remains advisory. It is given no additional repository permissions, no code-writing or finishing-touch actions, no merge-gate authority, no required check, and no paid or usage-based activity, and any future permission expansion needs a separate explicit Owner decision naming the exact capability and scope. The ruling records that the installation already holds write access to checks, code, commit statuses, issues, pull requests and workflows, scoped to Koshari; that is substantial residual capability and it is deliberately not widened, so its repository selection and its finishing-touch and code-writing actions are not changed. The ruling's own framing is that this is a governance-documents change: it records and applies a decision already taken and creates no authority, and it changes no financial policy, product scope, architecture, security posture, repository visibility or licensing. The clock runs from the moment a finding is raised or surfaced, not from when it is noticed in a later review, and it is satisfied by a recorded verification and disposition, not by a fix being finished. Where the honest date depends on another item, the row says what it waits on and carries the date that follows from that dependency.
- Related: D-002; D-009; D-015; D-035; O-004; docs/governance/coderabbit-review-partner.md; docs/governance/review-procedure.md; docs/audit/2026-12-06-coderabbit-findings-backlog.md
- Reference: Koshari Project Control Room, issue 3, comment 7453972980, authored by r4xvii on 6 December 2026 and relayed by Mohamed. No inbox entry and no decision packet.
- Packet: none (ruling issued in the Control Room, no packet opened)
- Status: active
- Transcription note: the Director did not write this ruling in docs/inbox/director.md and no packet carries it, so this entry was transcribed by Instinct from that comment and names it as the source rather than implying a document that does not exist. The ruling states its own limits: it is a governance-documents change and does not touch permissions, spending, visibility or licensing, and any widening of CodeRabbit's capability needs a separate Owner decision naming the capability and its scope. The backlog the ruling requires is written down at docs/audit/2026-12-06-coderabbit-findings-backlog.md, one row per finding with its owner, follow-up, slot and date, because the list it applies to had existed only as a report and had no owner or date anywhere.
## D-037
- Date: 2026-12-06
- Decision and authorized scope: Koshari 1.0 ships with a default category set, common only, and the choice of which set is delegated to Instinct (Owner's ruling). It supersedes D-021's deferral for 1.0, which left the question open and said it would be revisited when release scope made it necessary; release scope now makes it necessary. It also resolves the ambiguity D-019 left, where the entry said the category set stays the default starting set and stays editable without saying what that starting set is. The set is thirteen expense categories and four income categories: expenses بقالة, مطاعم, مواصلات, فواتير, إيجار, موبايل وإنترنت, صحة, تعليم, ملابس, البيت, هدايا ومناسبات, ترفيه, أخرى; income راتب, عمل حر, هدايا, أخرى. Each is seeded with its name in the language of the first run, Arabic or English, and the names are the ones listed above. The set is flat: no default subcategories.
- Authorizing role: Owner (Mohamed Ashraf), ruling of 6 December 2026, relayed to Instinct the same day. The choice of set was delegated to Instinct within the terms of that ruling.
- Conditions and exclusions: First run only. The seed is not a migration and must never overwrite an existing user's categories: a ledger that already holds any category keeps exactly what it has, and no launch afterwards adds, renames or reorders one. There is no savings category, because saving is a transfer between accounts rather than a category. There is no charity category. The seeded rows are ordinary user categories, not system definitions: the user may rename or replace them, nothing marks them as protected, and the only system-owned category in the database stays the canonical opening-balance one D-028 defines. This entry does not build a category rename, reorder or delete screen, which D-021 recorded as still open. It does not build F-041's nested default subcategories, which this ruling replaces with the flat set. It changes no other default, no account default and no feature scope beyond the category set.
- Related: D-019; D-021; D-028; F-041; F-040; F-003; F-004; docs/feature-map.md
- Reference: the Owner's ruling of 6 December 2026, relayed by Main in the Koshari Project Control Room. No inbox entry and no decision packet.
- Packet: none (ruling issued in conversation, no packet opened)
- Status: active
- Transcription note: the Director did not write this in docs/inbox/director.md and no packet carries it, so this entry was transcribed by Instinct from the relay of the Owner's ruling and names that source rather than implying a document that does not exist. D-036 is the Director's CodeRabbit ruling of the same day and lands before this entry in the log; this entry takes the next number rather than displacing it.

## D-039
- Date: 2026-12-06
- Decision and authorized scope: The merge gate is delegated to agents for ordinary work, and two classes of change keep the Owner's click (Owner's ruling, scoped by Main). (1) No paid model access, ever, without a separate decision from the Owner: no paid review products, no paid model APIs, no usage-based reviews, and no self-hosted orchestration, because there is no Linux host with Docker and none will be bought. (2) Delegated implementation routes through an agent CLI in GitHub Actions, Gemini CLI on a personal Google account at the free daily allowance of 1,000 requests, with the workflow file itself the policy and reviewable as code; Jules at 15 tasks per 24 hours is the fallback if that wiring cannot be made to work. (3) An agent may take its own pull request through to merge with no human click, provided all three hold: every required check is green on the exact head, the verdict names that same exact head, and the change touches nothing that guards the gate. (4) Two classes never merge without the Owner regardless of green checks: anything under the workflow files, branch protection or the ruleset, because an agent able to edit CI could weaken the gate it is meant to pass; and anything touching the money arithmetic, because correct financial math is the product's core promise. (5) The rule that no agent approves or merges its own work is scoped, not deleted. It holds absolutely for the two classes in (4) and is otherwise replaced by (3).
- Authorizing role: Owner (Mohamed Ashraf), answering the three owner-only questions on 6 December 2026. His answers, verbatim as relayed: "I don't pay anything."; "No & No i dont wanna be in i want it automated"; and, asked whether automated includes merging on its own, "You're the manager and the engineers you decide". The scoping in (1) to (5), the route in (2) and the two classes in (4) are Main's decision under that delegation, and Main stated it would tighten the policy if it proves too loose.
- Conditions and exclusions: This entry changes who may merge, and it changes nothing about what must be true before a merge: the required checks on the exact head and Gemini's verdict naming that same head stay required for every pull request, and no required check is weakened, removed or skipped to make an agent's merge possible. Nothing in (3) reaches the workflow files, branch protection or the ruleset, and nothing reaches the money arithmetic; those two classes keep a human decision, and the self-approval ban stays absolute for them. The ruleset description and branch protection are Main's to carry and are not edited by agents. No paid product, subscription, credit or usage is authorised by this entry, and (2)'s allowance is the free one: 1,000 Gemini CLI requests per day on a personal account, 15 Jules tasks per 24 hours. The pilot of (2) is opened as two changes: the workflow wiring, which is a workflow-file change and therefore stops at the Owner under (4), and a small subject change with no migrations and no CI edits, which an agent takes to merge under (3). This entry does not change financial policy, product scope, architecture, security posture, repository visibility or licensing.
- Related: D-002; D-009; D-012; D-015; D-035; D-036; docs/governance/review-procedure.md; docs/governance/coderabbit-review-partner.md
- Reference: relayed by Main on 6 December 2026, in conversation. No inbox entry and no decision packet. The Owner's three answers were given in conversation that evening; Instinct holds them only as relayed and records no message id for them, and says so rather than implying a record it does not have.
- Packet: none (ruling given in conversation, no packet opened)
- Status: active
- Transcription note: the Director did not write this in docs/inbox/director.md and no packet carries it, so this entry was transcribed by Instinct from the relay and names that source rather than implying a document that does not exist. D-037 and D-038 were already taken, by the category-set ruling and by the D-018 authority ratification, so this entry takes the next free number rather than displacing either. It records authority claimed and exercised in that relay; it does not itself create that authority.

## D-040
- Date: 2026-12-07
- Decision and authorized scope: A third class is added to D-039's item 4. Any change to `docs/governance/`, to `decisions.md`, or to any other document that states what agents are permitted to do, stops for Instinct, the orchestrating agent, before merge. Not for the Owner and not for an agent: Instinct. Green required checks on the exact head and a verdict naming that same head are still required for such a change; they are simply not sufficient, and a merge waits for Instinct's decision. The other two classes D-039 records are unchanged: workflow files, branch protection and the ruleset, and the money arithmetic, keep the Owner's click.
- Authorizing role: Instinct, the orchestrating agent, ruling of 7 December 2026, given after D-039 landed. Its reason, in its own terms: the agent that wrote the rule that grants agents the right to merge then merged that rule itself under it. The content was Instinct's, so nothing was smuggled, but the process was a loop, and the agent that writes a rule should not be the one that lands it.
- Conditions and exclusions: This applies from its own landing forward. D-039 as merged stands and is not reopened to carry this addition; the addition lands as its own change, and that change stops for Instinct, which is the rule's first test. The stop is a decision held by Instinct and is not delegated to an agent and not passed to the Owner. Nothing in D-039's item 3 changes for ordinary work, no required check is weakened, removed or skipped, and the exact-head verdict stays required everywhere. This entry creates no authority over repository settings, spending, financial policy, product scope or licensing.
- Related: D-039; docs/governance/review-procedure.md
- Reference: relayed by Instinct on 7 December 2026 in conversation. No inbox entry and no decision packet.
- Packet: none (ruling given in conversation, no packet opened)
- Status: active
- Transcription note: the Director did not write this and no packet carries it, so it was transcribed from the orchestrating agent's relay and names that source rather than implying a document that does not exist. It amends the scope of a class in D-039 without rewriting D-039, as Instinct directed.

## D-041
- Date: 2026-12-07
- Decision and authorized scope: The Director's Entry 037, relayed by the Owner, issues six workstreams and approves them. They are recorded in his order, which is the execution sequence. (1) Screenshot protection, first slice: an in-app option, enabled by default on fresh installs and user-disableable, covering screenshot and screen-recording protection and the recent-apps preview, persisting across restart, in both languages, on Android 10 and up. It touches no money and needs no migration, which is why it goes first, and it ships a test asserting what the screen draws. (2) Backup compatibility: older Koshari backups must stay restorable, with explicit version handling and regression tests, and the tests come first because a restore that silently loses data is the worst failure this app can have. Other-app import is explicitly a future direction, not permission to build a broad importer now; a future importer needs preview, mapping, reconciliation and explicit confirmation. (3) Card statements: the issued statement amount is preserved as an immutable historical snapshot; later payments, refunds and corrections stay separate traceable events that move the current balance and outstanding amount without rewriting the issued statement. This is money arithmetic, so it is designed before it is built and the design comes to the Owner before any of it merges. (4) AI permissions inventory: an evidence-based list of what AI tools currently hold and why, as a document. Do not change grants, add accounts or providers, share credentials or enable anything paid. The least-privilege assessment is the Director's, not ours. (5) CodeRabbit: opt-in, bounded, low-risk fix proposals only, in separate reviewable branches and pull requests. Excluded entirely: money calculations, ledger corrections, debt, migrations, backup and restore, encryption, authentication, privacy and security-sensitive code. No direct main writes, no self-approval, no self-merge, no gate bypass, no permission expansion, no paid usage. If that boundary cannot be enforced with the permissions it already has, autofix stays off and we say so. (6) A third AI partner is in the loop for planning, analysis, debugging, test design and self-review, distinct from the Director and from Gemini. It is not a reviewer and not an approver and gains no permissions. Its output is advice from a colleague, not evidence.
- Authorizing role: the Director, whose Entry 037 the Owner relayed on 7 December 2026, approving the workstreams and fixing their order. The relay also carries the Owner's absolute spend rule in his own words: he will not pay anything, not now, not in the future, nothing. That replaces the earlier "zero spend unless the Owner approves" wording: no credits, no subscription, no paid tier, no one-off purchase, no trial that converts to paid, and no proposal that only works if someone pays. A route that needs money is closed, and no paid option is left in a document as a fallback.
- Conditions and exclusions: Standing constraints are unchanged and are restated here as part of the relay: strict branch protection, zero spend with no exceptions, required CI, and a verdict on the exact final head. Work ships as small reviewable pull requests with regression tests, and nothing is bundled. Workstream 3 is money arithmetic and therefore stops at the Owner before any of it merges, under D-039 item 4; the design and the schema shape come to him first, not a pull request. Workstream 4 changes no grant, no account, no provider and no credential, and its least-privilege assessment belongs to the Director rather than to us. Workstream 5's exclusions are absolute and are not narrowed by convenience, and where the boundary cannot be enforced with the permissions CodeRabbit already holds, autofix stays off. Workstream 6 creates no review authority, no approval authority and no permission of any kind. This entry changes no product scope beyond the six items, no financial policy, no architecture, no security posture, no repository visibility and no licensing, and it authorises no spending of any kind.
- Related: D-039; D-040; docs/governance/review-procedure.md; docs/feature-map.md
- Reference: relayed by the Owner through Instinct on 7 December 2026, in conversation. The Director's Entry 037 itself exists in two places, both verified on 7 December 2026: `docs/inbox/director.md` on the branch `director/entry-037-owner-approved-directions`, opened as pull request 153 (open and unmerged, head `f7170c5e7eae32613904ded51086623b52547508`), and issue 3 comment 7466311349. Neither is on `main` while 153 is unmerged, so this entry is transcribed from the relay rather than from a merged document. No decision packet carries it.
- Packet: none (no packet was opened)
- Status: active
- Transcription note: this entry was transcribed by Instinct from the Owner's relay and names that source. The Director's own Entry 037 is written and exists, on the unmerged branch `director/entry-037-owner-approved-directions` at pull request 153 and in issue 3 comment 7466311349; because 153 is unmerged it is not part of the repository's record on `main`, which is why this entry rests on the relay rather than on a merged document. The six workstreams are recorded as they were relayed, in the Director's order; nothing in item 5's exclusions or item 6's no-new-permissions line was softened in transcription. D-041 is the next free number after D-040.

## D-042
- Date: 2026-12-07
- Decision and authorized scope: Workflow and governance-file changes move to autonomous execution. No Owner click and no Owner merge is required for them. Six conditions attach, recorded in the Director's words: (1) all required checks must pass on the exact final head; (2) the mandatory verdict must explicitly name and approve that exact head; (3) governance changes require Instinct's explicit pre-merge decision, recorded in the append-only log; (4) no change may remove, weaken, bypass or skip a required check or governance verification; (5) any proposed change to the required-check set, branch protection or the ruleset comes back to the Owner for a decision, not a repository action; (6) the Owner's reserved authority over money arithmetic remains unchanged.
- Authorizing role: the Director, ruling on 7 December 2026, carried by the Owner and relayed by Instinct. The Director declined to rule on the D-039 item 4 question himself when it was first put to him, left it to his own judgment on the letter, and then ruled in the terms above.
- Conditions and exclusions: D-039 and D-040 are not rewritten by this entry. What changes is the Owner-click requirement for the class covering workflow files, branch protection and the ruleset: it becomes autonomous execution under the six conditions, and condition 5 keeps any change to the required-check set, to branch protection or to a ruleset with the Owner as a decision rather than a repository action. The money-arithmetic class keeps the Owner's click unchanged, and condition 4 keeps every required check and every governance verification in place: nothing in this entry permits removing, weakening, bypassing or skipping one. This entry changes no product scope, financial policy, architecture, security posture, repository visibility or licence, and authorises no spending.
- Related: D-039; D-040; D-043; docs/governance/review-procedure.md
- Reference: relayed by Instinct on 7 December 2026. Instinct's explicit pre-merge decision under condition 3 is recorded with it: pull requests 159 and 151 were approved to merge once their required checks and exact-head verdicts were rechecked green, and this entry itself was approved.
- Packet: none (no packet was opened)
- Status: active

## D-043
- Date: 2026-12-07
- Recorded correction: D-041's Reference and Transcription note both say Entry 037 is on an unmerged branch and that pull request 153 is unmerged, and the note gives that as the reason D-041 rests on the relay. Pull request 153 merged on 7 December 2026 at `5ff700d829a1a95ed4f3dc382944abd6cd76ff67`, so Entry 037 is now part of the repository's record on `main`. That reasoning was true when D-041 was written and is not true now. D-041 otherwise stands unchanged: the six workstreams, their order, their provenance as a relay, and every condition and exclusion are unaffected. No line of D-041 is edited, because this log is append-only; this entry is appended instead, and a reader who finds the two documents disagreeing should treat D-041's "unmerged" clauses as historical.
- Authorizing role: Instinct, the orchestrating agent, on 7 December 2026, recording a change in repository state rather than a ruling. This entry adds no decision, changes no scope and grants nothing.
- Conditions and exclusions: This corrects a statement about the repository and nothing else. It does not reopen D-041, does not change the six workstreams or their order, and touches no product scope, financial policy, architecture, security posture, repository setting, permission, licence or spending.
- Related: D-041; D-040; D-042; pull request 153
- Reference: pull request 153, merged at head `5ff700d829a1a95ed4f3dc382944abd6cd76ff67`, read back from the repository on 7 December 2026.
- Packet: none (no packet was opened)
- Status: completed

## D-044
- Date: 2026-12-07
- Decision and authorized scope: Card statement issuance date (DR-005, issue #125). A statement may be issued only after its closing date has fully ended. It may not be issued on the closing date itself, and not on the morning of that date: the closing date has to be behind the user, not today. `IssueStatement` refuses a closing date that is not strictly before today, and the statement screen shows the most recent statement whose closing date has passed. The screen must make the next eligible issuance date clear, in both languages, shipped in the same change as the refusal, with a test on what the screen draws.
- Authorizing role: the Director, ruling on the Owner's delegation of D-018 (D-038), carried by the Owner and relayed by Instinct on 7 December 2026. The question is the one D-038 recorded as above Instinct's authority: whether the rule tightens to refuse same-day issuance or the wording moves to "on or after" the closing date. He chose the first.
- Conditions and exclusions: D-018 and D-038 are not rewritten by this entry; this entry supplies the rule they left open and the behaviour that follows from it. Nothing here changes when a statement becomes a draft, how the frozen cycle basis and due date are recorded under D-017, or what the statement contains: the owed-at-closing figure still counts every ledger entry dated on or before the closing date, and the rule now guarantees that the whole of that date has happened before the figure can be frozen. The copy requirement is part of the fix, not a follow-up: a disabled action with no explanation is not an acceptable implementation. No automatic issuance, no inferred approval, no timeout rule is added, and no posted financial event may be altered to make issuance succeed. No product scope, architecture, security posture, repository setting, permission, licence or spending is touched.
- Related: D-018; D-038; D-017; P-13; F-003; F-070; docs/decision-packets/DR-005/packet.md; issue #125
- Reference: relayed by the Owner on 7 December 2026 as the Director's ruling. Issue #125 records the defect this closes: `IssueStatement` required only that the closing date was not after today, and `CardStatementScreen` chose the closing date with `CardCycle.closingOnOrBefore`, which on the closing day returns that day.
- Packet: DR-005
- Status: active

## D-045
- Date: 2026-12-07
- Decision and authorized scope: An account period whose total does not fit the amount type (issue #141, option 2). The transaction rows are shown as they are, and the period total is displayed as unavailable when it cannot be represented. Valid rows are never hidden. The total is never derived from the closing and opening balances instead, because then the figure on screen would not be the total of the list above it. The read no longer refuses the period.
- Authorizing role: the Director, ruling on the Owner's delegated product questions and carried by the Owner, relayed by Instinct on 7 December 2026. The question is the one #141 recorded as Mohamed's: what a money screen says when it cannot say everything.
- Conditions and exclusions: the closing balance is unchanged and still the balance at the end of the period; only the movement total gains an unavailable state. The unavailable state is shown in both languages. No other screen, no reporting figure and no ledger posting rule changes. This does not settle the remaining six product questions, which stay on hold. No product scope, architecture, security posture, repository setting, permission, licence or spending is touched.
- Related: #141; #140; #139; F-011; P-01; AccountHistory; AccountDetailScreen
- Reference: relayed by the Owner on 7 December 2026 as the Director's ruling. The case is an expense of `-M` before the period and income of `+M` and `+1` inside it: the closing balance is one minor unit and representable, the movement is `M + 1` and is not.
- Status: active
