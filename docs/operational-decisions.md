# Operational decisions

A record of operational actions taken on the Owner's behalf that are not product rulings: account settings, tooling, access and process changes that have already happened and that a later reader would otherwise have to reconstruct from memory.

This file is append-only. It is deliberately separate from `decisions.md`, which holds the Director's finalized rulings and only those; nothing here is a ruling, an approval or a change to approved scope. An entry that needs a ruling gets one in `decisions.md` and is linked from here. Each entry states what changed, who directed it, what was verified afterwards, what was explicitly not changed, and anything still unknown.

## O-001 - 2026-12-05 - GitHub account email privacy enabled

- What changed: the GitHub account setting "Keep my email addresses private" was enabled on the account `iammohammedashraf` by an Instinct browser task, at Mohamed's direction routed through the Director.
- Verified afterwards: GitHub's own banner read "Your primary email address is now private"; both addresses on the account showed Private; and web Git now uses `285064211+iammohammedashraf@users.noreply.github.com`.
- Scope: that one toggle only. No email address was added or removed. No repository setting, visibility, licence or commit history was changed. No spending.
- Related: O-002

## O-002 - 2026-12-05 - "Block command line pushes that expose my email" turned off

- What changed: the GitHub account setting "Block command line pushes that expose my email" was turned off at Mohamed's instruction at 10:26 PM on 5 December 2026, on the same account. GitHub confirmed that commits pushed with a private email will no longer be blocked.
- State before we touched it: unknown, and recorded as unknown. The setting read On earlier the same evening; we did not set it, and its state before that is not known. It may have been enabled by GitHub alongside the privacy setting in O-001. This is an open observation, not a decision.
- Why it matters: while it was on, it could reject a command-line push whose commit author used a private email, and it had not been checked against Mohamed's actual Git configuration. It was turned off rather than investigated because the setting was blocking work and the Owner directed the change.
- Related: O-001

## O-003 - 2026-12-05 - F-020 pause resumed

- What changed: the temporary pause on F-020 (income and expense entry) ended. Mohamed confirmed at 10:31 PM on 5 December 2026 that he has finished his own work and is ready for work to continue, which is the exit condition D-027 sets.
- What it means: F-020 is the next slice, ahead of F-130. Its approved scope and sequencing are unchanged (D-008, D-025), and it stays in Koshari 1.0 as the next vertical slice.
- What it does not mean: nothing about F-020 was ever a scope hold or a rejection, and this entry changes no scope. D-027 remains the ruling; this records the event that ended the pause.
- Related: D-027; F-020

## O-004 - 2026-12-05 - CodeRabbit set up as first-pass engineering review partner

- What changed: CodeRabbit, already installed on this repository only, was given the role First-Pass Engineering Review Partner, advisory only, and `.coderabbit.yaml` was changed to match: Chill profile, concise evidence-first tone, standing and path instructions, learnings scoped to this repository with a 30-day approval delay, code-writing finishing touches off. The Owner approved it and the Director relayed it on 5 December 2026. Role, scope and exclusions: `docs/governance/coderabbit-review-partner.md`. Register entry updated in `docs/governance/application-register.md`.
- Verified: CodeRabbit's own Repositories page lists one repository, `koshari`. `@coderabbitai configuration` on the pull request showed the new configuration loaded, with the profile reported as Chill.
- Re-read: the installation's permission list on GitHub, on 5 December 2026 at about 11:51 PM EET, after the Owner approved GitHub's sign-in confirmation on his phone. GitHub's installation page for `coderabbitai` read: read access to actions, discussions, merge queues and metadata; read and write access to checks, code, commit statuses, issues, pull requests and workflows; repository access set to only selected repositories, with 1 repository selected, `iammohammedashraf/koshari`. That matches the 12:51 EET read-back in the register, so nothing changed. The read-and-write permissions remain residual capability, as the register already records.
- Plan, as seen on CodeRabbit's billing page on 5 December 2026: the organization is on CodeRabbit's default 14-day Advanced trial, ending 15 December 2026, and the page says it then moves to Free and nothing is charged. The usage-based products show as not enabled. Whether public-repository reviews continue after the trial is not proven. It is checked on 16 December 2026.
- Not changed: no merge authority, no independent approval, no policy authority, no new permission or repository selection, no spending. Gemini on the exact final head stays the only independent gate.

## O-005 - 2026-12-05 - Correction to the decision reference in O-003

- What was wrong: O-003 cites the F-020 pause ruling as D-027. On main, the ruling it describes (F-020 status, Owner availability pause, with the exit condition O-003 records) is D-029 in `decisions.md`. `decisions.md` has no entry numbered D-027 or D-028 on main at the time of this entry.
- What it changes: only the reference. O-003's account of what happened and when is correct as written. This entry is appended rather than editing O-003, because this file is append-only.
- Related: O-003; D-029

## O-006 - 2026-12-06 - The operational log is strictly append-only; the decisions.md exceptions do not apply to it

- What was ruled: the Director ruled, relayed by Mohamed and recorded here by Instinct, that this file is strictly append-only. An existing entry is never edited in place, never renumbered, and never has its status changed. A correction, clarification, supersession or reference repair is a new appended entry that names the affected entry and explains the change.
- What does not apply here: the two limited exceptions written into `decisions.md` (a status flip on a superseded decision, and renumbering a relayed entry to resolve a numbering conflict) stay limited to `decisions.md`. They do not extend to this file.
- Precedent: O-005, which corrected O-003's reference by appending, without modifying O-003.
- Related change: CodeRabbit's pending learnings were restated as two separate rules, one per file, and the earlier single-rule entry was disapproved. Both entries sit on the 30-day approval delay and nothing is active. Their stored wording was read back and checked against this ruling on 6 December 2026.
- Not changed: no product scope, financial policy, architecture, security posture, repository visibility, licence or spending. No existing entry in this file was touched.
- Related: O-003; O-005; O-004

## O-007 - 2026-12-17 - O-006's ruling has no message id and no decisions.md entry, and this note says so

- What this records: O-006 relays a ruling that this file is strictly append-only, given by the Director on 6 December 2026 and relayed by Mohamed. The entry names no numeric message id for that ruling, and `decisions.md` carries no entry recording it. The gap was raised as a CodeRabbit finding on pull request 105 and carried as item 63 of issue 122.
- What was searched: the Owner's own messages of 5 to 7 December 2026 in the observation record, for anything about this file or its append-only rule, and `decisions.md` for an entry describing the ruling. Neither turned up. The citation could not be recovered from the record available to Instinct.
- What stands: the ruling stands as relayed rather than as ruled in place. Nothing here withdraws it or narrows it: O-006's rule is the rule, and this entry applies it to O-006 itself, which is left exactly as written.
- Why this is a note and not a `decisions.md` entry: an entry written on 17 December for a ruling given on 6 December would date the record to the wrong day and would put words into it that were not ruled in that form. The honest record is that the ruling is known through a relay whose citation is missing, which is what this entry says.
- Not changed: no rule, no product scope, no financial policy, no architecture, no security posture, no repository setting, no licence and no spending. No existing entry in this file was edited.
- Related: O-006
