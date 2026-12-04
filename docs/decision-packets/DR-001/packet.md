# DR-001 Gam3ya admin-fee modes

- Status: answered
- Opened: 2026-12-04
- Requested by: Instinct (from the Koshari builder's gap report)
- Approval class: Owner
- Authority required: Owner: financial policy (money rule; ruling 55924059 holds all financial-correctness code until the Owner decides)
- Related: Step 2.4 Gam3ya, P-09, F-080, Control Room issue #3, issue #33
- Ruling: D-014 in decisions.md (Owner, telegram 58129077). Note: ID D-014 is the expected next number; confirm it matches decisions.md when committing.

This packet is a backfilled, low-risk test of the decision-packet workflow. The decision was already made; it exists to prove the Director can navigate a packet and its evidence.

## 1. Decision requested
How should a Gam3ya circle charge its admin fee: per contribution, once at payout, or both as a per-circle setting?

## 2. Context and why now
P-09 decided the admin fee is an expense, but not when or how it is charged. F-080 lists "admin fee" as a circle attribute with no schedule. The ledger posts exact expense events on exact dates with exact amounts, so the choice decides posting dates, payout math (full pot vs pot minus fee) and when net worth moves. Blocked: Step 2.4 only. Trash/restore and 2.3 cards continued.

## 3. Options and consequences
1. Fee per contribution (fixed or %), expensed as each contribution is paid. Matches schemes where the admin skims each round. Payout stays the full pot. More expense events.
2. Fee once from the pot at payout (fixed or %). One expense event; pot received is net. Simplest. Does not fit per-round schemes.
3. Support both modes on the circle (per-contribution or at-payout, fixed or %). Most faithful to real Gam3yas. Largest code and test surface.

## 4. Instinct's recommendation
Builder's lean: option 3 if the Owner uses or expects both styles, otherwise option 2 as the simplest correct start.

## 5. Independent reviewer findings
None. This is a policy question, not a code review. Implementation PRs for 2.4 will carry their own Gemini verdicts.

## 6. Evidence
- Builder's gap report (options block): [evidence/01-builder-options.md](evidence/01-builder-options.md)
- Owner ruling: [evidence/02-owner-ruling.md](evidence/02-owner-ruling.md)
- Prior hold on financial-correctness code: ruling 55924059 (see decisions.md)
- Image access probe (synthetic, no real data; 480x240 red/green/blue bands with the text "ACCESS PROBE PNG-7Q2 - no real data"): [evidence/03-access-probe.png](evidence/03-access-probe.png)
- PDF access probe (synthetic, no real data; one page with the text "ACCESS PROBE PDF-3K9 - no real data" and a red triangle). The Director cannot open PDFs, so read it as text and image: [evidence/04-access-probe.txt](evidence/04-access-probe.txt) (`pdftotext -layout`) and [evidence/04-access-probe-page-1.png](evidence/04-access-probe-page-1.png) (page render at 150 dpi). The original stays as [evidence/04-access-probe.pdf](evidence/04-access-probe.pdf)
- Control Room: https://github.com/iammohammedashraf/koshari/issues/3

## 7. Risks, assumptions, unknowns
- Percentage rounding, early cancellation and member dropout are NOT decided. The builder must stop and escalate if these create undecided money semantics. They are explicitly outside the ruling.
- Assumption: the fee mode is a per-circle setting.
- Correction path: a new DR and a new D-### that names D-014 as superseded.

## 8. Existing rulings touched
Builds on P-09 (admin fee is an expense). No existing ruling is changed.

## 9. Ruling
2026-12-04, Owner, telegram 58129077: option 3. Both modes on the circle, each fixed or percentage. Fee mode is a per-circle setting. Both modes and both variants must be modelled. The ledger must post exact expense events on correct dates for whichever mode is chosen. Recorded as D-014.

## Director access check (the end-to-end test)
Through your GitHub connector, open and confirm, then report what you could and could not see:
1. `docs/decision-packets/INDEX.md` and `README.md`
2. This packet and both files in `evidence/`
3. `decisions.md`, entry D-014 (does it reference DR-001?)
4. Issue #3 and issue #33 (can you read the issue body and the comments?)
5. A pull request and its review comments (for example PR 32) and its commit list
6. Any milestone or label
7. An image or PDF in the repo, if one exists (say "none found" if not)
