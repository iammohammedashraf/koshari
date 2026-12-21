# Koshari

An offline-first, EGP-focused personal finance app for Android.

Koshari is a manual-first money tracker for people who keep their accounts in Egyptian pounds. It
holds the whole picture locally: accounts, a balanced ledger, credit-card statements and settlements.
It has no network permission at all, so nothing leaves the phone and there is no sync, no analytics
and no cloud backup.

**Status: pre-1.0, Phase 1.** The version is `0.1.0-phase1` and only debug builds exist. There is no
release build, no signed release, and no release key in this repository. Do not treat anything here as
release-ready.

## What it is for

Most personal finance apps assume a bank-connected, multi-currency, cloud-synced life. Koshari assumes
the opposite: you type what you spent, in one currency, on one phone, and the app keeps a record that
adds up. Every amount is an integer number of piastres, every entry balances, and a correction is a
reversal rather than an edit, so history stays honest.

Arabic and English are both first-class. The app ships a per-app locale, so Koshari can be in Arabic
while the rest of the phone is in English.

## Principles

- **Local only.** The manifest declares no `INTERNET` permission, and `ci/manifest-check.sh` fails the
  build if that permission or cloud auto-backup ever appears, reading its two files from
  `MANIFEST_CHECK_ROOT` so its selftest can run against a temporary copy instead of editing the
  tracked ones. `ci/apk-manifest-check.sh` then reads
  the built APK: `allowBackup` must be false, and `android:dataExtractionRules` must be declared and
  point at packaged rules that exclude every storage domain from both cloud backup and device
  transfer, so the Android 12+ path is checked and not only the older switch. There is no telemetry
  and no crash reporting service.
- **Money is never floating point.** Amounts are integer minor units with an explicit currency. A
  `Double` in a money path is a bug.
- **The ledger balances.** Entries post balanced legs. Posted entries are not mutated; corrections are
  compensating reversals.
- **Fail closed.** A read that cannot be trusted fails rather than inventing an owner or a balance.
- **Nothing is claimed that is not tested.** Behaviour is covered by unit tests, Robolectric tests on
  the JVM, and an emulator smoke lane.

## What works today

Verified against the current tree:

- Account list, with archived accounts kept out of new postings but still in net worth.
- Add account for six kinds: cash, bank, wallet, savings, credit card and pay-later. The ledger
  model also defines a deposit kind, which no screen offers yet.
- Credit-card statements: draft, issue, and a cycle that freezes on issue so later changes to the
  card's cycle days cannot rewrite an issued statement.
- Settle a card as a transfer from a funding account, including the case where the payment exceeds the
  statement's remaining due.
- Minimum payment recorded exactly as the issuer prints it. Koshari never calculates it.
- English and Arabic, with RTL, and Arabic-Indic digits in Arabic money formatting.
- The shared motion layer and transition host.
- Backup and restore: one versioned file, in clear or encrypted with a passphrase, with optional
  record groups. A restore is checked before it replaces anything, keeps the ledger it replaced, and
  can be undone.

## What is not built yet

This is not a complete app, and the gap is large. Not built: transaction entry and the numeric keypad,
transfers, split transactions, edit and delete with trash, bulk edit, filters and search, categories
and budgets, savings goals, debts, loans and instalment screens, recurring payments, reports and
exports, settings, statement import as a screen, and the customisable navigation
of F-127. The current two-item Accounts / Statements bar is a temporary placeholder by ruling, not a
navigation design.

The approved 1.0 scope is 65 of the 85 inventoried features, plus two features added during planning (F-104 and F-108). The full inventory, with every feature
classified as in scope, deferred or excluded, is `docs/01-feature-inventory.md`.

## Architecture

Eight Gradle modules, with a strict dependency direction: UI depends on domain; domain depends on the
core modules and the data layer; the core modules depend on nothing.

| Module | Purpose |
| --- | --- |
| `core-money` | Money as integer minor units, exact decimal rates, rounding and splitting. Pure Kotlin. |
| `core-ledger` | Ledger events, posting rules, balance rebuild, integrity check. Pure Kotlin. |
| `core-plans` | Plan models in pure Kotlin: budgets, goals, loans, instalments, card statements, recurring series, outlook. |
| `domain` | Use cases that drive the ledger and the store. |
| `data` | Room entities, DAOs, migrations, the backup container, the schema history. |
| `core-importer` | Reading and validating a backup file for migration. |
| `app` | Compose screens, the theme and typography, the motion layer, the transition host. |
| `macrobenchmark` | Instrumentation-only frame timing and baseline-profile generation. Never shipped, and its test APK removes the `REORDER_TASKS` permission that `androidx.test:core` brings in, because nothing here reorders activities. |

Stack: Kotlin, Jetpack Compose with Material 3, Room over SQLite, kotlinx-serialization, Gradle.
Exact versions, module inventory and SDK levels are generated from the build files into
`docs/generated/project-facts.md`; that file is the authority, not this paragraph.

## Building from source

Requirements: JDK 21, Android SDK platform 37 and build-tools. The repository carries a Gradle
wrapper pinned to Gradle 9.9.3, and the wrapper's distribution checksum is set, so the first run
downloads that exact distribution rather than whatever is installed. CI runs the same wrapper through
`gradle/actions/setup-gradle`.

```bash
./gradlew --no-daemon test               # unit tests, every module
./gradlew --no-daemon assembleDebug      # debug APK at app/build/outputs/apk/debug/
```

The instrumented lanes need KVM and an emulator image:

```bash
gradle --no-daemon :app:connectedDebugAndroidTest   # API 29 smoke lane
```

When the smoke lane fails, a final step prints the instrumented test results into the job log, so a
red run names its failing test instead of only pointing at an artifact.

The `verify` job uploads two artifacts, not one. `ci-results` carries the unit-test reports and
uploads with `if: always()`, so a failure brings its evidence; `debug-apk` carries the built debug
APK and uploads with `if: success()`. The APK is the output the merged-manifest check exists to
refuse, so a run that failed that check must not publish an installable binary beside a passing
run's.

The unit tests and the instrumented tests share one source directory, `app/src/testShared`, which
`app/build.gradle.kts` adds to both test source sets. The Compose wait budget, `UI_WAIT_MILLIS` in
`ui/UiWait.kt`, lives there, so a change to it reaches both lanes instead of leaving one of them with
a number of its own.

The `verify` job caches the `android-all` jars Robolectric downloads from Maven Central. Robolectric
fetches them itself, outside Gradle's dependency cache, and that fetch failed twice on the night of
6 December, taking the whole job down and burying whatever was behind it. The cache key carries the
Robolectric version, so a version bump fetches again rather than reusing a jar that no longer
matches. A cache miss is not a failure: the step fetches the way it did before. Nothing about the
test invocation changes, so a failing test still fails the job.

`ci/motion-lane.sh` and `ci/benchmark.sh` are the API 36 lanes. They are path-scoped and
non-blocking, and their frame numbers are diagnostic, never a smoothness claim. The motion lane
counts the retries its keyboard step needs, prints each one with the window focus it happened at, and
states the count per locale in the job log, so a pass that needed none and a pass that needed four
cannot read alike. `ci/benchmark.sh`
clears its artifact directory at the start of every run and refuses to run unless the caller declares
the device disposable, because it changes display size, density, animation scales and the keyguard. It
asserts the state it measures in, refuses to measure a debuggable app, stops before installing
anything when the build fails, launches the app inside the measured block so launch frames are in the
percentiles, keeps each rule's benchmark data before the next rule can overwrite it, quotes the frame
percentiles in the job log, and bounds every adb and Gradle call so a wedged device or build fails
the run instead of hanging the job. `ci/benchmark-selftest.sh` proves those checks against a fake
device and a fake Gradle, so they are tested in the `verify` job on every pull request.
`ci/motion-lane-selftest.sh` does the same for the motion lane's failure paths, because the lane is
non-blocking and a check in it that cannot fire is invisible until the next real run: against the
same fakes it fails on a refused build, a refused install of either APK, a failed test run, a
missing still, a still whose pull failed while still writing something, a missing recording and a
missing keyboard retry count, and passes when a pass produces its evidence. The pass directory on the
device is this run's own — `files/motion-lane/<run>-<attempt>/<locale>` — and is cleared before each
pass, so a retry note or a still an earlier run of the same locale left behind cannot be read as this
pass's evidence. The stills are taken on a fixed one-second cadence and the test asserts the interval
it actually achieved, writing it beside them as `cadence.txt`, so the archived sequence carries a
known timing rather than whatever an action happened to leave behind. Each still is captured from the
app's own root and carries the app's surface alone; the recording beside it is `screenrecord`, which
the platform offers for the display only, and the lane's evidence file says so rather than claiming a
scoped capture it does not have. The evidence file also
records, for each pass, the locale it requested, the direction it expected and the locale the device
reported, so two passes that swapped locales, or a set that quietly did nothing, cannot leave stills
nobody can tell apart afterwards. The pull's own exit
status is checked, not only whether the file has bytes: `adb` writes its errors to stdout, so a
refused pull used to leave a non-empty file that the lane counted as a still. The lane also records
the device it borrowed before it changes it, and puts the display size, density, three animation
scales, the soft-keyboard switch, the lock timeout and the IME list back afterwards, so a reused
runner does not end up with animations on and a keyboard setting it did not ask for.

The motion lane's path filter is the list of files whose change makes motion worth re-measuring:
everything under `ui/`, any `AndroidManifest.xml` at any depth, the resources, the instrumented
tests, the root package's own files, the locale and screenshot-protection settings, the notification and reminder code, and the
build and workflow files the lane itself depends on. A change outside that list skips the lane, and
the filter runs the lane rather than skipping it whenever it cannot answer, whether the base does not
resolve, the diff fails, or the match errors. A skipped lane is a lane that measured nothing, so the
filter is written to be wrong in the direction of running.

`ci/docs-check.sh` is the documentation gate: generated files must match their generator, internal
links must resolve, every numbered document that anything in the tree cites must exist, the claims
register must point at code and a test, and the governance files must stay append-only. Two of those checks need a comparison base. `ci/resolve-docs-base.sh` picks it: a
pull request compares against its base branch, a push to `main` against the commit that was there
before it. A run that cannot resolve a base fails instead of skipping the checks, and
`ci/docs-base-selftest.sh` proves the gate still discriminates: a clean append passes, and an edit, a
deletion and a reorder of an existing governance line each fail, in `decisions.md` and in
`docs/operational-decisions.md`, as does deleting a governance file outright. The comparison is
`ci/check-append-only.py`: the head file's first lines must match the base file, because a removed
bullet renders as `-- ...` and a diff pattern cannot see it. `decisions.md` keeps its three written
exceptions: a status flip to superseded, renumbering a relayed entry, and the one sentence in its
preamble that stated the numbering rule before the Owner moved allocation to Instinct, which is
named for that sentence alone and is not a licence to edit the preamble; the operational log has
none of them, by O-006. Run it locally with `bash ci/docs-check.sh`; without a base it skips those two
checks and says so.

Every action in every workflow is pinned by commit SHA, with the human tag in a trailing comment, so
a tag moving cannot change what runs in the gate. They are on their current majors: `actions/checkout`
and `actions/cache` v5.1.0, `actions/setup-java` v5.7.0, `gradle/actions/setup-gradle` v5.0.2,
`actions/upload-artifact` v5.0.0, `actions/dependency-review-action` v5.0.1, and
`reactivecircus/android-emulator-runner` v2.36.0, which has no newer major. The v4 actions were the
ones still running on Node 20.

`.github/workflows/dependency-review.yml` runs on every pull request to `main` and reads the dependency
graph, failing when the change introduces a dependency with a known vulnerability at low severity or
above. It is read-only, `contents: read`, and it is not in the required-check set: it reports beside
the gate rather than holding a merge. The graph it reads is enabled on the repository, and the job
fails with a 403 from the dependency-graph API rather than passing on nothing when it is not, which is
what the first run of the job did before the graph was turned on.

`ci.yml` runs one job set per workflow and ref. The concurrency group is the workflow name plus the
ref, so two pull requests never share a group and a new push to a pull request cancels the run it
supersedes. A push to `main` is never cancelled, because a cancelled run there would leave a merged
head with no checks. Workflow permissions are read-only by default, `contents: read`; a job that
needs more says so on itself, which is why `docs-verify` still carries its own block.

`.github/workflows/gemini-verdict-check.yml` keeps one comment on each pull request in step with the
Gemini exact-head verdict. It is advisory: not a required check, not a merge gate, and it cannot
block or allow a merge. It runs on comment events only: a `pull_request_target` trigger was removed
on the Director's ruling (Koshari Project Control Room, issue 3, comment 7453691279) because it
failed at startup on every run in this repository's configuration, and enabling it through
repository Actions settings would have been a security-setting change nobody authorised. So the
comment is recalculated on a pull request conversation comment - the `issue_comment` event, on a
comment posted, edited or deleted - and it reports the head it reads when the run executes, which is
that moment or later if a push lands between the comment and the run. An inline review comment or a
review submission does not trigger it. A push that no conversation comment has followed
does not move it, so the CURRENT in its heading means current at the moment checked, not current now,
and its Current head and Checked rows read the same way. A fresh conversation comment recalculates it
against the head the pull request actually has. It reads that head and its complete comment
history,
and edits a single comment of its own rather than posting a new one each time. It reports CURRENT
APPROVAL, CURRENT REJECTION, STALE, STALE SCOPE, CONFLICT, INCOMPLETE, INVALID, PENDING or
UNVERIFIED (also when the last verdict at this head names a base that cannot be placed on the base
branch, which outranks the verdicts before it), and it
reports UNVERIFIED when it cannot read the history rather than implying a verdict it did not see.
It fails closed. A read that times out, is cut short, or stops at the 1,000-comment pagination limit
means the history cannot be established, and the check then publishes UNVERIFIED and overwrites the
status comment it already has, so an earlier approval is never left standing as if it still applied
to the current head. When the comments cannot be read at all it posts a fresh UNVERIFIED comment
saying that any earlier one is no longer asserted. A failed write is not a read failure: the write
can land and still come back as a failure, so the recovery re-reads the history first and, when the
status comment already carries the status this run decided, leaves it alone rather than writing
UNVERIFIED over a current status from a snapshot taken before the write (issue 120, item 19). When
the write did not land, the status comment is set to UNVERIFIED and the run summary carries the
failure. The authorised transcriber is also the repository owner and the pull
request author, so the allowlist establishes who may post a verdict, not that Gemini produced it.
A verdict names more than the head. The fenced block carries `HEAD`, `BASE`, `MERGE-BASE` and
`DIFF-SHA256`, and the checker recomputes the last three from the live base on every run: `BASE`
has to be a commit the base branch contains, `MERGE-BASE` has to be the merge base of the live base
and the head, and `DIFF-SHA256` has to be the identity of the change set between those two commits,
which is a SHA-256 over each file's name, status, added and removed line counts, blob sha and
previous name, sorted by name. A verdict that names this head but not this scope reads as `STALE
SCOPE`, with the divergence named, and the gate fails on it. That is what makes the base-scope
check in `docs/governance/review-procedure.md` auditable rather than asserted: before it, the
parser read `VERDICT` and `HEAD` and nothing else, so a verdict could be shown to name a commit and
could not be shown to have been written against a base at all (issue 208, the Director's ruling of
8 December 2026, comment 7526617734). `python3 ci/gemini-verdict-check.py --print-scope --pr
<number>` prints the whole block for a pack, head included, from one pull request snapshot and from
the same code that validates it, so the two cannot drift: the head a verdict names and the change
set its digest describes come from the same response, and a block copied with its placeholders
still in place is `INVALID` rather than an approval. The block is parsed one line at a time, with the leading decoration stripped before the key is looked for: an earlier pattern described that decoration with three quantifiers that could all match the same characters, so a line of spaces or asterisks that never reached a key made the matcher backtrack and the cost grew faster than the line did (issue 120, item 18). The accepted forms are unchanged, and `ci/gemini-verdict-selftest.py` carries a case with a 12,000-character line of decoration and a one-second bound. What the identity does not prove: that the text pasted into the review chat was that
diff. It binds the change set the verdict names, not the paste. And a change set at the
comparison's 300-file cap has no identity this can establish, because one comparison reports at
most 300 files and does not say when it truncated, so the gate fails closed there rather than
digesting a partial list. The cost, stated rather than hidden: a verdict posted before this change
names no scope, so it reads as `INCOMPLETE` and every open pull request needs a fresh review under
the new form.

`ci/gemini-verdict-selftest.py` runs in the `verify` job and proves the parser against the two real
PR 90 verdict comments, the sticky comment's creation, update, recreation and duplicate collapse, the
the scope matrix (a base off the branch, a moved merge base, a changed change set, a missing
scope line, and an ancestry that could not be read), the gate's scope handling and its failure when
the scope cannot be read at all, the stale and conflict transitions, concurrent runs, the pagination limits, the API failure paths, the
transport failures that used to escape (`IncompleteRead`, a socket timeout, a reset connection, a
body cut short without an exception), and the transition from an existing CURRENT APPROVAL to
UNVERIFIED in each of those cases. Its fault injection keys on the request method as well as the path
and the page, so a fault that means "this read was cut short" cannot land on a write instead, which
every response otherwise passes through (issue 120, item 20). It also asserts the workflow's security
boundary from the workflow file itself.

`.github/workflows/pr-agent.yml` runs the open-source PR-Agent as a second advisory reviewer, so
review capacity no longer depends on one reviewer's hourly limit. It reads a pull request through the
GitHub API and posts one persistent guide comment plus inline findings, the way CodeRabbit does. It is
advisory in the same mechanical sense: not a required check, not in the ruleset, and no approval
authority, because `enable_auto_approval` is false on purpose: 0.51.0's `/review` can post an
approving review when it finds nothing. A failed run is recorded on the pull request as a review that
did not complete, never as a merge block. Its token reads contents and writes pull-request comments
only; it cannot push, merge or approve. It runs on `openai/gpt-oss-120b` through the Groq free plan on
a dedicated `GROQ_API_KEY` secret, so it costs nothing, and the repository's existing `GEMINI_API_KEY`
is untouched. Behind that model it carries a fallback chain, `openai/gpt-oss-20b` then
`qwen/qwen3.8-27b`, because each Groq model has its own free-plan bucket (8,000 tokens a minute and
100 requests a day each), so a request one model refuses is tried on the next rather than ending the
review; `num_retries` is 1, so a rate-limited bucket is not spent on repeats before the fallback is
tried. It triggers on pull request opened, reopened and ready-for-review, and on a `/review`
comment once this workflow is on the default branch, because GitHub starts an `issue_comment` workflow
from the default branch and from nowhere else. Its role, scope and exclusions are in
`docs/governance/pr-agent-review-partner.md`, recorded as D-093.

`ci/pr-agent-review-present.py` names what the standing reviewer did on a pull request's exact head: PRESENT when a run on that head completed and every finding it posted is answered, FINDINGS-OPEN when some finding has no reply and no written disposition, ABSENT-IN-PROGRESS, ABSENT-FAILED or ABSENT-NOT-RUN when no run completed, and HEAD-MOVED when the head changed while it ran. It identifies the reviewer's findings by the marker it writes into its own comments, because it posts as the same bot login as the verdict check's status comment. It is advisory: it annotates the run and exits zero, and a week of real runs is what says whether it is worth making it block (issue 120's reviewer change, recorded for PR #381).

`.github/workflows/verdict-status.yml` publishes the exact-head verdict as a commit status, context `verdict/gemini-approval`, which is the check the Owner intends to make required; activation is on hold while issue 208 is open. A commit status belongs to a commit rather than to a pull request, so the workflow carries three rules that narrow the window in which a status can outlive the pull request that earned it (issue 208). They do not close it. It publishes success only when the pull request the run evaluated is the only open pull request at that head and the gate passed for that same head, and the description names the owner. A pull request that closes without merging withdraws the approval on its head in the same run. And it recalculates on pull request opened, reopened, synchronize, ready_for_review, converted_to_draft and closed as well as on comment and push events. Those pull request events cannot run it directly, because a `pull_request` workflow executes the pull request's own definition and no step holding `statuses: write` may come from a definition a pull request can edit: `.github/workflows/verdict-recalc.yml` runs on them with no permission and no checkout and finishes in seconds, and the publisher watches it with `workflow_run`, which runs the default branch's definition. Editing that trigger cannot buy an inherited green, because an inherited status needs a byte-identical tree and so the same head SHA, and `ci/verdict-gate-guard.sh` lists the file anyway. The window between a pull request opening and the recalculation landing is one publisher run against five required checks that take minutes, which is bounded rather than zero, and the procedure says so. That makes these rules defence in depth rather than the boundary that closes issue 208: the Director's ruling of 8 December 2026 (issue 208, comment 7509470045) keeps the issue open, keeps the verdict advisory, and names a merge queue as the preferred zero-timing design once the repository is in an arrangement GitHub offers it to. `ci/verdict-status-selftest.py` runs in the `verify` job: it proves the publish decision's failure matrix, the close and merge paths, the event resolution for comments, pushes, manual runs and `workflow_run`, and it replays the sequences that used to leave a stale success standing, asserting after every event that a success on a head has exactly one open owner and that the owner has a current approval naming that head.

**The same publisher also writes the required check.** Since PR #320 it publishes that decision a second time, as a completed check run named `verdict-present` on the pull request's exact head, which is why the workflow holds `checks: write`. The reason is a property of the events rather than a preference: a run started by `issue_comment` attaches its own check runs to the default branch, so a verdict posted after a push could not otherwise reach the head it names and every pull request needed that job re-run by hand once the verdict existed. Both publications carry the same decision, so neither can be green where the other is red, and a check publication that is rejected exits non-zero and leaves the check missing on that head, which blocks the merge rather than passing it. The `verdict-present` job in `.github/workflows/verdict-gate.yml` has since been removed, in the change that carries its own row in `docs/governance/verdict-gate-changes.md`: the publisher is now the only thing that reports the verdict, and it carries the CodeRabbit disposition step that used to run inside that job. What remains in `verdict-gate.yml` is the guard, which exists because a `pull_request` workflow executes the pull request's own definition.

## Offline-first and your data

- The database lives in the app's private storage. On Android 10 and later it sits behind file-based
  encryption tied to the device screen lock. That protects a powered-off or stolen phone. It does not
  protect anything once the phone is unlocked, and the app has no lock of its own, by choice.
- Android cloud backup is disabled in the manifest, and data-extraction rules exclude the app's data.
- No `INTERNET` permission means no sync, no remote crash reporting and no third-party SDK phoning
  home. It also means there is no server-side copy if you lose the phone.
- The on-device schema is version 18, and every version is a migration in `data/.../Migrations.kt`
  with a committed Room schema under `data/schemas/`. An app upgrade migrates an existing database
  forward in place, and a backup written by a newer schema is refused rather than reinterpreted, so
  an older app can never read a file it does not understand. Version 16 added a category's own
  colour, icon and order, each defaulted so an upgraded ledger reads exactly as it did. Version 17
  rebuilds `ledger_leg` so a leg carries foreign keys to the account and the category it names: the
  ledger already refused such a leg when it posted, and now a database written by anything else
  cannot hold one either. Version 18 moves each existing budget into its history, starting at the
  same month and with the same limit and rollover setting. Backup format 3 preserves that history;
  older Koshari backups with a single row per budget still restore. Format 3 cannot be restored on
  the previous app, even when no budgets are included. Keep a pre-upgrade backup if you may need
  to return to it; work saved after upgrading can only be recovered by a compatible newer build.
  Exports that exceed the reader's 32 MiB limit fail before any file is written. There is no
  full-fidelity export above that limit; a smaller selective export is not a replacement for one.
  If a restore undo was interrupted just before upgrading, the new build must validate the kept
  ledger with the new schema before it can finish. If validation cannot run, for example because
  there is not room for the temporary copy, startup and scheduled backup wait without replacing
  either ledger. Free space outside the app and retry; do not clear app data. When possible, finish
  an undo before updating.
- Koshari does not describe itself as secure, bank-grade or safe, because none of those words would be
  accurate. `docs/04-threat-model.md` states what the protections do and do not cover.

## Roadmap

Sequencing is ruled, not improvised. The order is: finish the accounts slice; local backup and restore
before users accumulate real data; debts and instalments; Gam3ya; the backup import; the month at a
glance; then budgets. The rulings and their conditions are in `decisions.md` (D-025 in particular).

## Contributing

This project is not accepting outside contributions yet. When it does, the rules are already fixed:

- `main` is PR-only. No direct pushes.
- A PR merges only with green required CI and an explicit, attributable Gemini-via-Google-AI-Studio
  APPROVE on the exact same final head commit. A green run never substitutes for the review, and a
  review of an earlier head is not a review of the current one.
- Documentation changes travel with the code change that makes them necessary.

## Licence

Koshari is licensed under the **GNU General Public License, version 3 only** (SPDX: `GPL-3.0-only`).
The full text is in [`LICENSE`](LICENSE).

In plain terms: you may use, study, share and modify this code, and if you distribute a modified
version you must make its source available under the same licence. It is copyleft, so it cannot be
folded into a proprietary product. Version 3 only, not "or later": the project grants no option to
relicense under a later version.

## Copyright

Copyright © 2026 Mohamed Ashraf, for the original Koshari materials whose rights the project owner
holds. Third-party components keep their own licences and notices; see `THIRD_PARTY_NOTICES.md` and
`COPYRIGHT.md`. The notice is deliberately limited: it does not claim every file, and it does not
claim authorship the record cannot support.

## Trademarks

The licence covers the software, not the name. No permission is granted to use the Koshari name or
logo as a mark, or to imply endorsement. No trademark registration is claimed.

## The verdict gate

`.github/workflows/verdict-gate.yml` reports whether a pull request's head carries a verdict that names it. It is advisory: it is not in the required-check set, and nothing about it changes branch protection. `ci/gemini-verdict-check.py --gate` is the check itself, and `ci/verdict-gate-guard.sh` fails when a pull request changes the gate's own definition without a record on the base branch. See `docs/governance/verdict-gate-changes.md`.

The other half of that question is checked the same way. `python3 ci/coderabbit-disposition-check.py --pr <number>` reads the pull request from the API and prints every CodeRabbit finding that carries neither a reply by someone other than CodeRabbit on its own thread nor a written disposition naming its id, together with every review that announces more inline comments than it returns, and exits non-zero when a finding is undispositioned or a review on the head being reviewed announces more than it returns. A review that announces more inline comments than it returns fails the run on the head being reviewed, and is printed as a note naming its head when that head has since moved, since it cannot be dispositioned against the current one. It separates three states: answered with a written decision, resolved with nothing written, and open with nothing written, and it exits non-zero on the last two, because a thread closed by CodeRabbit is not a decision we made. It runs as a step in `verdict-status`, the publisher that writes the verdict, before the verdict is looked for, so a head with an undispositioned finding shows a red `verdict-present`. Because that workflow runs on every comment event as well as on a push, writing the disposition is itself what re-evaluates the check, and there is no separate re-run to do. The step passes the head its run resolved and reads the live head after it has collected the history, failing when the two differ. That binds the disposition step and not the verdict step, which reads the live head again, so a head that moves between the two reads belongs to the head the run was triggered for and gets its own run. That job is not in the required-check set, so the step reports and does not block a merge by itself; what makes it a precondition is the review procedure, which says a verdict is not requested until the check passes. What it cannot see — a finding answered after a merge, a finding placed outside the diff, a withheld comment against a deleted one, an id merely mentioned in a comment — is stated in that procedure.

A missing pass is a third state and it has its own check. `python3 ci/coderabbit-review-present.py --pr <number>` asks the API one question: is there a CodeRabbit review whose commit is the head being merged? It separates five answers rather than two. `PRESENT` is a pass on that head. `ABSENT-SKIPPED` is no pass with the integration's check completed without one, and it quotes the check's own words, because those are what distinguish a refused pass (the hourly free allowance) from one never asked for: it prints the title when the title says something and every summary line that is not that title, since a completed check titled `Review completed` whose summary says `Review rate limited` is a refusal that the title alone would hide. `ABSENT-IN-PROGRESS` is a pass still running, which has posted nothing yet and cannot be told from a refusal except by reading again. `ABSENT-NOT-RUN` is nothing having asked the integration at all. `HEAD-MOVED` is the head changing under the run. It exits non-zero on every answer but `PRESENT`, and `--warn` reports the same thing without failing, for a lane that should show a warning. It says in its own output what it cannot prove: that the review read every file, that it is complete, or that anything was dispositioned, which is the check above. `ci/coderabbit-review-present-selftest.py` proves it tells the five states apart, with the API replaced so it needs no token and no network. It runs as an advisory step in `.github/workflows/verdict-status.yml`, after the disposition step and before the publication, with `--warn`: an absence annotates a warning and changes no decision, no check joins the required set, and the step is recorded in `docs/governance/verdict-gate-changes.md` before it lands.

A verdict's answer form no longer carries a model line that decides anything (D-101). The reviewer's block is the reviewer's words: it may name a `PLATFORM:` or a `Model:`, and neither is required or read, because four passes on one head named four different models while the run settings never moved, so neither line is evidence about which model answered. What the check reads instead is one operator-attested line in the same comment and outside the block, `RUN: <model id exactly as the run settings show it>`, with a screenshot of those settings attached to the comment. That line has to name an approved reviewer. Everything else the gate validates is unchanged: the verdict word, `HEAD`, `BASE`, `MERGE-BASE`, `DIFF-SHA256`, the required checks and the reviewer account's approval on the exact head. Verdicts posted before the rule took effect keep the rule they were posted under, so the change is not retroactive. Neither the `RUN:` line nor the lines it replaced proves which model answered; what would is moving the verdict out of the implementer's hands entirely, which replaces the approved route rather than editing this one. The ruling, its date and what it trades are recorded in `docs/governance/review-procedure.md` and in D-101 in `decisions.md`.

The guard's protected inventory is the whole enforcement boundary, not only the two files the gate job runs: `.github/CODEOWNERS`, `.github/workflows/verdict-gate.yml`, `.github/workflows/verdict-status.yml`, `.github/workflows/verdict-recalc.yml`, `.github/workflows/ci.yml`, `ci/gemini-verdict-check.py`, `ci/gemini-verdict-selftest.py`, `ci/verdict-gate-guard.sh`, `ci/verdict-gate-guard-selftest.sh`, `ci/verdict-status.py`, `ci/verdict-status-selftest.py`, `ci/coderabbit-disposition-check.py` and `ci/coderabbit-disposition-check-selftest.py`. A file outside that list can be removed or weakened by an ordinary pull request without the guard noticing. `.github/CODEOWNERS` is in the list because the merge boundary this repository is moving to rests on it: a pull request could delete it and remove the boundary in the same merge that would have needed it. The merge-hold files are deliberately absent until their own design has been reviewed and accepted. `ci/verdict-gate-guard-selftest.sh` pins the list and compares the guard's declaration as bash reads it, so an entry added without quotes fails the comparison instead of passing unseen, and its per-file cases run over every path in the pinned list. The comparison starts at the merge base of the base branch and the head, not at the base branch's tip, so a branch cut before an unrelated change to one of these files passes while a pull request that touches one still fails: comparing the tip with the head failed pull request #382, which was branched before #381 landed and carried nothing in the gate. The record's own rule is what the guard enforces on a row: the pull request number, what changed, why and who decided it all have to be there, and a row that leaves one of those cells blank is not an exemption.
