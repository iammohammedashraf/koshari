# 6. Provenance and licence register

This register records facts about where Koshari came from and what may be done with it. It is not
legal advice, and no lawyer has reviewed it, as instructed.

It is maintained on `main` from this change onward. The earlier copy lived only on `phase0/pack`;
Director Entry 031 (`inbox/director.md`, entry 031, requirement 5) asks for the corrected record to
be part of the normal project record rather than an unmerged branch.

## 6.1 Source relationship

Koshari is a new codebase written in Kotlin. Its feature inventory is behavioural: it records what the
predecessor app did, not its text or its code.

The predecessor is the owner's personal fork of an open-source Android expense tracker, licensed
GPL-3.0, at commit `49c41eeb32bb66dd22a8d3a7a4eaafc90204be41` (2026-12-01 22:26:14 +02:00). Director
Entry 031 identifies the repository by name. This register refers to it as the predecessor app on
purpose: the standing instruction is that the predecessor is not named as a product identity anywhere
in the project, and the identifier lives in the governance record where it is needed for verification.

What crosses from the predecessor into Koshari: the behavioural inventory, and one file format (6.4).
Nothing else is copied.

## 6.2 What the comparison found

Method: a repository-local comparison of the Koshari tree against the baseline commit above, on three
measures: textual overlap between the two trees, table and column names, and the shape of the data
model.

Result as reported to the Director and recorded in Entry 031: very low textual overlap, no shared table
names or named columns, and substantial differences in the data model. Entry 031 treats these as
evidence of independent implementation, and explicitly not as a legal determination that Koshari is or
is not a derivative work.

A perfect clean-room process cannot be claimed. AI agents, including the builder agent, read the
predecessor's source while preparing the plan and the inventory. That is why the licence direction in
6.3 is the conservative one rather than the permissive one.

## 6.3 Licence decision and what is in the tree

Director Entry 031 (2026-12-05) withdrew the earlier Apache-2.0 selection and selected GPL-3.0 as the
project-licence direction. It records this as a risk-based project decision, not a legal finding, and
allows Apache-2.0 to be reconsidered only if a qualified legal assessment later supports that route.

Applied in pull request #82 (merge commit `dbcdfc8`, whose second parent is the branch commit `b5d8270`):

- [`LICENSE`](../LICENSE) is the official GNU GPL version 3 text, unmodified, pinned by sha256 in
  `ci/license.sha256` and verified by `ci/license-check.sh` in the required `verify` job, so an edit to
  it cannot pass review unnoticed.
- The licence is **GPL-3.0-only** (SPDX), not "or later": the project grants no option to relicense
  under a later version. [`README.md`](../README.md) states this and the practical consequences.
- [`COPYRIGHT.md`](../COPYRIGHT.md) limits the ownership claim in three recorded ways: third-party
  components keep their own rights, copyright in AI-generated material is uncertain in some
  jurisdictions, and the shared commit identity is not a record of who wrote each line.
- [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md) inventories the dependencies the project
  declares directly, and `generated/dependencies.md` is generated from the build files. Two limits are
  recorded there and here rather than smoothed over: transitive dependencies are not listed, so a
  release build's resolved graph is the authority for that wider set, and the check that keeps the two
  files together (`ci/docs-check.sh`) matches each coordinate as a substring, so a longer coordinate can
  satisfy a shorter entry. The inventory is therefore a maintained record, not a proof of completeness.
  Every component shipped inside the APK is Apache-2.0. The licence text is tracked at
  `licences/Apache-2.0.txt` because the project's own `LICENSE` is the GPL and does not carry it. That
  file is in the repository and is not packaged into the APK, so a recipient of a build does not
  receive it with the artifact: a distributor has to include it alongside the APK.
  Apache-2.0 is compatible with GPLv3, which is why the combination is permitted at all.

What GPL-3.0-only means in practice: anyone who receives a built copy may use, study, share and modify
the code, and a distributor of a modified version must make its source available under the same
licence. It cannot be folded into a proprietary product. It does not make the project's own copyright
claim broader than [`COPYRIGHT.md`](../COPYRIGHT.md) states.

## 6.4 The importer exception

`core-importer` (`LegacyBackup.kt`, `Importer.kt`) reads the predecessor's backup files. Two formats are
handled: the plain full-table JSON export, and the encrypted container (14-byte ASCII magic
`EXPENSY_ENC_V1`, 16-byte salt, 12-byte nonce, AES-256-GCM with a PBKDF2-HmacSHA256 key, 100,000
iterations, 256 bits).

This is the engine only. No import screen exists yet (F-132 is recorded as partial, engine only), so an
owner cannot import through the app today. The engine converts three tables: accounts, categories, and
transactions. Every other table in the file is read only to be counted in the preview, so an owner can
see what was in the file without that material being converted.

The importer is kept deliberately. Entry 031 requirement 2 says not to delete it, not to rewrite
history, and not to strip attribution to make the comparison look cleaner. It is recorded here as a
compatibility component with a known provenance, not as fresh invention.

The container handling is a reimplementation written in this project's own words, and the format
constants above are the only place the predecessor's name survives in the tree, because they are the
bytes on disk. Reading a file format creates no licence obligation; the GPL obligation attaches to
copied code, and the conservative licence direction in 6.3 covers the wider question anyway.

## 6.5 Third-party components

The authoritative inventory is [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md), kept in step with
`generated/dependencies.md` by `ci/docs-check.sh`. What it records today:

- Shipped inside the APK: Kotlin standard library, Jetpack Compose, Room, WorkManager,
  kotlinx-serialization and their transitive dependencies. All Apache-2.0. Transitive components are
  resolved at build time; a release build's resolved graph is the authority for that wider list and is
  recorded before any release is distributed.
- Build-time only, not distributed: Android Gradle Plugin, the Kotlin compiler and plugins, KSP, Gradle,
  the JDK, the Android SDK, and the Room annotation processor.
- Test-only, not distributed: JUnit 4 and 5, Robolectric, AndroidX Test, Compose UI test, kotlin-test and
  the macrobenchmark libraries. One exception is recorded rather than glossed:
  `androidx.compose.ui:ui-test-manifest` is declared `debugImplementation`
  (`app/build.gradle.kts:70`), so it is packaged in a debug build, and CI builds and uploads a debug
  APK. No release build carries it and nothing distributed to a user comes from it; it is named here
  because "not distributed" would be untrue of the debug artifact CI publishes.
- Bundled assets, fonts and artwork: none in the tree today. The app declares no launcher icon and
  bundles no font files. The approved typography is Plus Jakarta Sans for Latin and IBM Plex Sans Arabic
  for Arabic, both OFL-1.1; when those files enter the app, the notices file gains their copyright lines
  and licence texts in the same change. The OFL conditions are: bundling is allowed, selling the font on
  its own is not, and a modified file may not keep a Reserved Font Name.

The earlier version of this register listed font licences as already attached. That is superseded by
the state recorded above: the texts join `licences/` when the font files join the app.

## 6.6 AI-generated code

Koshari is written largely by AI agents under the owner's direction, with GPT in a review-only role and
Gemini through Google AI Studio as the independent reviewer of every merge. Two limitations follow and
are recorded rather than glossed:

- AI-written code may resemble public code and may contain mistakes. Every financial rule is protected
  by a test. Every direct dependency is recorded in the notices file; shipped transitive dependencies
  are not listed there yet, because they are resolved at build time, and a release build's resolved
  graph is what records them before any release is distributed.
- Prompts and outputs may be seen by the AI service providers' systems. No private financial data is
  given to the builder for development; test data is invented.

## 6.7 Baseline record

The behaviour inventory was read from this exact build:

- Version 1.10.2.1 "Ledger Check", build 46.
- Source commit `49c41eeb32bb66dd22a8d3a7a4eaafc90204be41` (2026-12-01 22:26:14 +02:00).
- APK asset `app-release.apk`, 31,385,857 bytes, SHA-256
  `45e73c89f85bb9ee13c2b30cf356c095ba3ea53a97dade620a8df008e59d2ad1`. GitHub's own digest for the
  asset matches the download.
- Built by GitHub Actions run 46737762822 on that commit (success). The release tag `personal-build` is
  movable and now points at a different commit, so the commit-to-APK link rests on the build run, not
  on the tag.
- Signing certificate SHA-256
  `b72cc76e08a9ba298bfa483af50b04c109a8fdcb5003b3da352421235cd55566`, extracted from the APK's signing
  block and equal to the value pinned in the predecessor's build workflow. The predecessor's private key
  is held outside its repository as a CI secret; Koshari gets a different key.
- Decision (Telegram 46575898): the predecessor is not frozen, stopped or changed for Koshari. The two
  projects stay separate and the predecessor keeps developing. The record above is simply the baseline
  the behaviour inventory was read from, and freezing is no longer a condition for anything.
- Known issue in the baseline: its background auto-pay worker and its foreground app can open the
  database at once ("database is locked"); it retries and the run passes. Nothing about that issue is
  inherited by Koshari, whose storage is Room with a single writer.

## 6.8 Maintenance

This register is updated in the same change as anything it records: a new dependency, a font entering
the app, a change to the importer's scope, or a licensing decision. It records facts and decisions; it
does not grant permission and it does not narrow the licence.
