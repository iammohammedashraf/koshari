# CodeRabbit findings backlog, written down

The verified list of open CodeRabbit findings on merged code, written down for the first time on 6 December 2026. It was delivered as an audit report and existed only as a report, which is why nothing in it had an owner or a date. The Director's ruling of the same day (Koshari Project Control Room, issue 3, comment 7453972980) forbids an unowned or undated backlog, so this file is that backlog and the index: every row carries a named owner, a linked follow-up, a target slot and a target date.

The findings were verified against `main` at `4ecf489` before this file was written, and the dispositions below are that verification's outcome. A row is closed when its fix is on a merged head with the regression coverage the row names, not when its thread goes out of date.

The owner on every engineering row is Instinct (engineering), accountable to Mohamed. The five follow-up issues carry their own rows, so each reads on its own: #118 backup and restore, #119 ledger and plans, #120 gate and workflow, #121 insights and UI, #122 docs and tests.

Dates are real. Where a group needs longer than a day, the date says so and the row says what makes it longer. Where a row waits on another, it says what it waits on and takes the date that follows from it.

## A. Data loss and financial correctness, before the next release

Items 1 to 4 are not waiting on a slot. They are staging in PR #112 and are held only by that merge and its verification, so their date is that merge, not a scheduled slot.

| Item | Source PR | Finding | Location | What breaks | Disposition | Owner | Follow-up | Slot | Target date |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | #104 | 4813952609 | `data/src/main/kotlin/com/instinctappsv8/koshari/data/BackupService.kt:204-207` | swapIn deletes the live database files then copies the replacement; the fallback at :208-227 runs only on an exception, so a process kill between delete and copy leaves no ledger, and nothing reconcil | Accepted, staging in PR 112 | Instinct (engineering), accountable to Mohamed | #112 | PR 112 (in flight) | PR 112 merge plus verification |
| 2 | #104 | 4813952608 | `BackupService.kt:132-141` | restoreFrom exports, then closes, then swaps. A write committed between export and close is in neither the restored file nor the snapshot. | Accepted, staging in PR 112 | Instinct (engineering), accountable to Mohamed | #112 | PR 112 (in flight) | PR 112 merge plus verification |
| 3 | #104 | 4813779294 | `app/src/main/java/com/instinctappsv8/koshari/ui/BackupScreen.kt:84-96` | The export reads the passphrase from remembered state when the picker returns; after activity recreation that state is empty and the callback cannot tell a chosen clear backup from lost state, so an e | Accepted, staging in PR 112 | Instinct (engineering), accountable to Mohamed | #112 | PR 112 (in flight) | PR 112 merge plus verification |
| 4 | #104 | architecture 5 | `architecture 5, BackupService.kt:56` | canUndo is a file-existence check, so a snapshot left by a failed restore offers Undo and a stale snapshot can replace newer transactions. | Accepted, staging in PR 112 | Instinct (engineering), accountable to Mohamed | #112 | PR 112 (in flight) | PR 112 merge plus verification |
| 5 | #9 | architecture 4 statements | `architecture 4 statements, LedgerStore.kt:403-418 and Daos.kt:120-137` | saveLoan and saveInstalmentPlan take no expected version, and posting and the plan save are separate transactions. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 6 | #17 | architecture 12 | `architecture 12, core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Ledger.kt:308` | A correction reverses inside allowBoundPosting, skipping the bound-account guard. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 7 | #11 | 4769912855 | `data/src/main/kotlin/com/instinctappsv8/koshari/data/Backup.kt:263-330` | A restore can succeed with loan schedules the app cannot load. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 8 | #54 | 4804397647 | `core-ledger/.../Posting.kt:15-33 and Model.kt:46-47` | A card or pay-later opening balance is posted as credit, wrong sign for a liability. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 9 | #4 | 4763316318 | `core-plans/src/main/kotlin/com/instinctappsv8/koshari/plans/Loans.kt:69-73, 149-172` | Overdue interest can be reported as future and skipped. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 10 | #18 | architecture 2 | `architecture 2, core-plans/.../Gam3ya.kt` | A caller losing the returned snapshot cannot recover; the retry is refused as stale and there is no re-read. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 11 | #25 | architecture 1 | `architecture 1 (deferred), Backup.kt:184-195` | A selective backup omitting expected income while registrations are unconfirmed restores successfully with pending rows dropped. | Deferred | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |

## B. Gate and security

| Item | Source PR | Finding | Location | What breaks | Disposition | Owner | Follow-up | Slot | Target date |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 12 | #1 | 4764070412 | `.github/workflows/ci.yml:1-11` | No permissions block, so the verify job's token carries the repo default. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 13 | #1 | architecture A1 | `architecture A1, ci/apk-manifest-check.sh:56-64` | The APK gate never resolves android:dataExtractionRules. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 14 | #1 | architecture A2 | `architecture A2, ci.yml:45-52` | The debug APK uploads with if: always() under the same name, so a failed gate still publishes a downloadable APK. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 15 | #71 | 4807038105 | `PR 71` | The path-guard Director check classifies by the author field, which the committer controls. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 16 | #71 | 4807038120 | `PR 71` | The cutover revokes the unsigned fallback before the signed-commit requirement is proven. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 17 | #71 | architecture 2 | `architecture 2, same doc:22-28, 32-37` | The role table promises a write boundary the main-only check does not provide. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 18 | #94 | 4811698043 | `ci/gemini-verdict-check.py:51-54` | Super-linear backtracking in the comment parser. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 19 | #94 | 4812328176 | `ci/gemini-verdict-check.py:455-472` | The recovery path can write from a pre-POST snapshot and drop a posted verdict. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 20 | #94 | 4812328179 | `ci/gemini-verdict-selftest.py:108-118` | The fault key ignores the method. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |

## 21. Recorded as resolved, not scheduled

Item 21 is the D-018 authority question. It is not code and not an engineering finding: it is settled by Mohamed's own delegation, which is the authority D-018 was asking about, and what it needed was the record, not a fix. Resolved. Reference: D-018 in `decisions.md` and Mohamed's delegation of 6 December 2026. No slot, no date.

## C. Minor code, each with its line

| Item | Source PR | Finding | Location | What breaks | Disposition | Owner | Follow-up | Slot | Target date |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 22 | #104 | 4813952607 | `BackupService.kt:143-150` | previous.json can be left partial with a true canUndo. | Accepted | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 23 | #104 | architecture 4 | `architecture 4, BackupService.kt:124` | The whole document is read into memory before validation. | Accepted | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 24 | #104 | architecture 7 | `architecture 7, BackupScreen.kt:196` | Close enabled while busy. | Accepted | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 25 | #107 | 4814209098 | `app/src/main/java/com/instinctappsv8/koshari/ui/KoshariApp.kt:96-120` | System Back unhandled in transfer, reconcile and edit-account. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 26 | #8 | architecture 2 and 3 | `architecture 2 and 3, LedgerStore.kt:83-97` | Every historical event converted inside the write transaction before the staleness check. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 27 | #8 | architecture 4 | `architecture 4, domain/src/main/kotlin/com/instinctappsv8/koshari/domain/UseCases.kt:200-206` | Creating a subcategory replays the whole ledger. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 28 | #25 | architecture 2 | `architecture 2, LedgerStore.kt:359, 389` | verifyStoredIntegrity scans the full trail per owner on every write. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 29 | #20 | architecture 1 | `architecture 1, core-plans/.../Budgets.kt:98-113` | spent sums every month before selecting one. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 30 | #97 | 4812299169 | `PR 97` | Month count narrowed to Int before the cap check. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 31 | #99 | 4812745613 | `Reporting.kt:170` | Savings rate returns null for negative net income. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 32 | #99 | 4812745621 | `Reporting.kt:197` | Savings rate can wrap sign on extreme amounts. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 33 | #66 | 4806303216 | `app/src/main/java/com/instinctappsv8/koshari/ui/AddAccountFlow.kt:152-169` | The retry runs inside the SQLiteConstraintException catch, so its IllegalArgumentException escapes to an unhandled screen coroutine. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 34 | #66 | 4806303236 | `app/src/test/.../OpeningCategoryTransactionTest.kt:190-210` | The test does not require an outcome from both threads. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 35 | #54 | 4804397630 | `AccountsScreen.kt:58 and AddAccountScreen.kt:47-55` | Form route and draft lost on recreation. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 36 | #54 | 4804397684 | `AddAccountScreen.kt:86-101` | Some account kinds unreachable at narrow width or large font. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 37 | #7 | 4766059472 | `Ledger.kt:569-572` | Restore refuses a valid reversal whose conservation sum overflows. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 38 | #7 | architecture D5 | `architecture D5, data/src/main/kotlin/com/instinctappsv8/koshari/data/Migrations.kt` | Nothing enforces account and category references. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 39 | #7 | architecture D6 | `architecture D6, LedgerStore.kt:83-95, 521` | Versions replaced without a revision check and a zero-amount recognition can advance a version with no event. | Accepted, after item 5 | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 40 | #2 | architecture B4 | `architecture B4, Ledger.kt:386-390` | Posting accepts an event whose inverse overflows Long.MIN_VALUE. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 41 | #2 | architecture B6 | `architecture B6, Ledger class` | Validation and publishing are not serialized. | Accepted | Instinct (engineering), accountable to Mohamed | #119 | Slot 2 | 10 December 2026 |
| 42 | #77 | 4808342300 | `PR 77` | Recording loses real-time motion, old stills can be exported for a pass that never reached them, and the capture is the whole display. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 43 | #77 | 4808342303 | `MotionLaneTest.kt:267-274` | The Add-button check accepts up to 100px of IME overlap. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 44 | #77 | 4808342305 | `ci/motion-lane.sh:96-103` | A remote error accepted as a still. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 45 | #77 | 4808342314 | `ci/motion-lane.sh:60-67, 167` | Locale per pass not archived. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 46 | #77 | 4808342322 | `4808399780, architecture 3 and 4, ci/motion-lane.sh:188, 41-42, 206-208` | A failed pull can leave an earlier recording; disabled IMEs excluded from recovery; cleanup does not restore a reused device. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 47 | #77 | architecture 2 | `architecture 2, ci.yml motion path filter` | A manifest-only change does not start the lane. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 48 | #78 | 4808913731 | `macrobenchmark/build.gradle.kts:36-41` | test-APK permissions arrive with the dependency. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 49 | #78 | architecture 1 and 2 | `architecture 1 and 2, ci/benchmark.sh:100-121, 257-258, 245-255` | Device-wide settings changed without verifying the target is disposable; a reused output directory can pair old results with the current commit. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 50 | #96 | 4811835644 | `MotionLaneTest.kt:238-256` | Foreground recovery outside the keyboard deadline. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 51 | #96 | 4812083612 | `MotionLaneTest.kt:261 and ci/motion-lane.sh:112-122` | A failed pass can report an earlier pass's retry count. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |
| 52 | #98 | 4812628291 | `app/src/main/java/com/instinctappsv8/koshari/ui/InsightsScreen.kt:83-93, 194-203` | Previous month's figures under the new month's label. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 53 | #98 | 4812628294 | `InsightsScreen.kt:98 and KoshariApp.kt:78-80` | Surface draws under system bars. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 54 | #98 | 4812628310 | `InsightsScreen.kt:216, 167` | Empty copy cannot tell no spending from no ledger. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 55 | #98 | 4812628313 | `InsightsScreen.kt:330` | Digit preference not applied to percentages. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 56 | #98 | 4812628315 | `InsightsView.kt:42-43` | Income-only month reads as empty. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 57 | #98 | 4812628320 | `InsightsView.kt:99-104` | Shares above 100% not preserved. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 58 | #100 | 4812968348 | `4812968360, InsightsScreen.kt:144, 158, 167` | Year navigation reuses month labels and copy. | Accepted | Instinct (engineering), accountable to Mohamed | #121 | Slot 4 | 13 December 2026 |
| 59 | #37 | 4799682430 | `docs/decision-packets/DR-001/packet.md:36-37` | Probe answers in the packet. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 60 | #69 | 4806896048 | `app/src/test/.../FormReachabilityTest.kt:78, 92, 96, 100` | Test compares clipped bounds. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 61 | #74 | 4807412566 | `app/src/main/java/com/instinctappsv8/koshari/ui/motion/MotionTransform.kt:50-56` | The comment's guarantee is stronger than the code. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 62 | #72 | 4807074205 | `docs/design/motion.md:81, 87-102` | Per-spring stagger delay unspecified. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 63 | #105 | 4813974929 | `docs/operational-decisions.md:42-52` | O-006 records a Director ruling with no decisions.md entry. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 64 | #108 | 4814622071 | `app/src/test/.../EntryScreenTest.kt:354-355` | Test rejects a device date that becomes Cairo's date during setup. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |

## D. Docs and tests

| Item | Source PR | Finding | Location | What breaks | Disposition | Owner | Follow-up | Slot | Target date |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 65 | #104 | 4813952598 | `app/src/test/.../BackupScreenTest.kt:79-120` | No test opens the restore picker or enters a passphrase. | Accepted | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 66 | #104 | 4813952602 | `BackupScreenTest.kt:107-121` | The test writes restore-snapshot/previous.json by hand, depending on canUndo being a file check. Must be rewritten with item 4. | Accepted, rewritten with item 4 | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 67 | #104 | 4813952610 | `data/src/test/.../BackupExpectedIncomeTest.kt:145-151` | The assertion checks only protectedEventOwners. | Accepted | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 68 | #104 | 4813952613 | `data/src/test/.../BackupServiceTest.kt` | No test reaches the swapIn recovery branch. | Accepted | Instinct (engineering), accountable to Mohamed | #118 | Slot 1 | 8 December 2026 |
| 69 | #104 | 4813952620 | `docs/feature-map.md:115` | F-130 listed unverified while :93 marks it Done. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 70 | #100 | 4812968369 | `docs/feature-map.md:83` | F-104 still says no surface. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 71 | #94 | 4812328183 | `README.md:136-137` | An unconfirmed write is called no change. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 72 | #35 | 4799474320 | `docs/decision-packets/TEMPLATE.md:37` | Template asks authors to copy the ruling. | Accepted | Instinct (engineering), accountable to Mohamed | #122 | Slot 5 | 14 December 2026 |
| 74 | #5 | architecture E1 | `architecture E1, ci/manifest-check-selftest.sh:8-12` | The self-test uses the tracked backup policy as a writable fixture, registers restoration before verifying the backup, and does not check cleanup succeeds. | Accepted | Instinct (engineering), accountable to Mohamed | #120 | Slot 3 | 12 December 2026 |

## 73. Recorded as resolved, not scheduled

Item 73 is the D-019 and D-021 matter, which Mohamed ruled on. It is recorded here as resolved with that ruling as its reference: Koshari 1.0 ships with a default category set, common only, and the choice of which set is delegated to Instinct. No slot, no date.
