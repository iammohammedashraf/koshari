# Merge-gate audit notes, PRs 75 to 79

As of `main` at `c4e7edf61d7432f1380d58aad640b66c7d4db3c9` (5 December 2026).

This file records, for each of the five pull requests merged on 5 December 2026 before branch protection existed, what the repository can show about the gate those merges passed: the exact merged head, the required CI evidence on that same head, and whether a Gemini verdict tied to that head is recorded here. It is an append-only record. It does not rewrite merge metadata, and it does not restate any approval that the repository does not hold.

## The gate at the time

Branch protection on `main` came into force on 5 December 2026 at about 09:15 UTC. Every merge below happened before that. The gate was therefore procedural, not enforced: required CI had to be green and a Gemini-via-Google-AI-Studio verdict had to exist on the exact final head, and the merge was made by someone choosing to honour that. Nothing in GitHub would have stopped a merge that skipped either half.

That is the fact these notes exist to preserve. It is not a finding against any individual merge; it is the state of the record.

## PR 75 — Add MotionHost, scoped to a list and its detail

- Merged head: `b9cf7229a32f2daf18e2bbdde0beee151a63658e`
- Merge commit: `336add3a58c9dab08d518cec3fa22285871aeb3f`
- Merged at: 2026-12-05 00:27:59Z
- CI on that head: `verify` success, `emulator-smoke` success, CodeRabbit success. These two workflows were the entire CI gate at that time; the motion jobs did not exist yet.
- Gemini verdict: No Gemini verdict is recorded in this repository for this head.
- Gate: procedural. Branch protection did not exist.

## PR 76 — Add a CodeRabbit config: assertive profile, path guidance, tone

- Merged head: `8e7317ea2f14abada0c07ce79ce8430d7b1d9724`
- Merge commit: `a6925dc5f29e78f75ffe25eb16408ac922a3713a`
- Merged at: 2026-12-05 00:50:30Z
- CI on that head: `verify` success, `emulator-smoke` success, CodeRabbit success.
- Gemini verdict: No Gemini verdict is recorded in this repository for this head.
- Gate: procedural. Branch protection did not exist.
- The pull request body states, in its own words: "Not merged: this repository merges only on an explicit independent verdict tied to the exact full head, and CodeRabbit is not that gate." That sentence is quoted here exactly as written, and the record above is what the repository actually holds: no verdict on the head.

## PR 77 — Add the API 36 motion lane, path-scoped and non-blocking

- Merged head: `7110356b067f8047bf263e99848e05ffa14a9195`
- Merge commit: `719fd33269d3d4d32b3d7d0517aa8e8af4c8cd7c`
- Merged at: 2026-12-05 03:29:55Z
- CI on that head: `verify` success, `emulator-smoke` success, `motion-lane` success, `motion-paths` success, CodeRabbit skipped.
- Gemini verdict: No Gemini verdict is recorded in this repository for this head.
- Gate: procedural. Branch protection did not exist.

## PR 78 — Add the macrobenchmark module, frame timing and baseline-profile generation

- Merged head: `7827720a3ea698606556b1d43054658ca506df7c`
- Merge commit: `8c662f52a4366a9a3c7470a1cbbc1b19cedd178d`
- Merged at: 2026-12-05 08:48:35Z
- Required checks on that head, all green: `verify` success, `emulator-smoke` success, `motion-paths` success, `benchmark-paths` success.
- Optional job on the same head: `benchmark` cancelled. It is marked `continue-on-error`, it is not a required check, and it produced no measurement. It failed its first assertion because the benchmark target APK was debuggable, then ran to its 30-minute ceiling and was cancelled.
- The two facts are kept apart deliberately: four required checks green, one optional job cancelled with no measurement produced. The green gate and the failed optional job describe different things and neither substitutes for the other.
- Gemini verdict: No Gemini verdict is recorded in this repository for this head.
- Gate: procedural. Branch protection did not exist.

## PR 79 — Record Director ruling: CI outage does not waive merge gate (Entry 027)

- Merged head: `f13d88ffb94da2267bc5e6ce5c6ec22fd27e79a1`
- Merge commit: `e88b820fda27eee269cf52b70f7611991da9f5a6`
- Merged at: 2026-12-05 08:51:04Z
- CI on that head: `verify` success, `motion-paths` success, `emulator-smoke` success, `motion-lane` skipped, `benchmark` skipped.
- Gemini verdict: No Gemini verdict is recorded in this repository for this head.
- Gate: procedural. Branch protection did not exist.

## What changed afterwards

From 5 December 2026, `main` requires a pull request and the four required checks (`verify`, `benchmark-paths`, `emulator-smoke`, `motion-paths`) with enforcement applied to administrators and no bypass list. The Gemini gate remains manual: GitHub cannot enforce the existence of a verdict, so it stays a merge checklist item and is recorded by posting the verdict as a comment on the pull request at the exact head it covers.

## Dated note, 7 December 2026: the live gate, read from GitHub

The paragraph above records what was true on 5 December 2026 and is left as written, because an audit note is a record of a moment rather than a description that is kept current. Read directly from the classic branch-protection rule on `main` on 7 December 2026, the state is:

- **Five checks are required, not four:** `verify`, `benchmark-paths`, `emulator-smoke`, `motion-paths` and `docs-verify`.
- Enforcement applies to administrators and there is no bypass list.
- Force pushes and deletions are blocked.
- **Required approvals are zero.** GitHub requires a pull request but does not require anyone to approve it, so the platform does not prevent a self-merge.
- **"Require branches to be up to date before merging" is off.** A pull request can be green on its own head and merge after `main` has moved.
- There are no repository rulesets. The gate is classic branch protection, and any sentence that calls it a ruleset is describing something that does not exist.
