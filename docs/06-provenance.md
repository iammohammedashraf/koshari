# 6. Provenance and licence register

No lawyer review, as you instructed. This register records facts honestly, it is not legal advice.

## 6.1 Ownership and licensing of the old app
- Old app: Expensy-Personal, your fork of mina-android/Expensy. Licence: **GPL-3.0**. Anything copied or adapted from it carries GPL-3.0 obligations, including publishing source to anyone you distribute the app to.
- Koshari plan: written fresh in Kotlin. The inventory is behavioural only (what the app does), not copied text or code. A fresh Kotlin app is a new work, but **a perfect clean room cannot be claimed**: AI agents (including me) have read the old source while preparing this plan.
- Consequences: (1) If you only use Koshari privately, GPL distribution duties do not arise. (2) If you ever publish or share it, you must either release it under GPL-3.0 or re-check how close it is to the old code. Choose after Phase 1; the safe default is to treat Koshari as a GPL-3.0 derivative if shared.
- Your own ownership: You own what you commission, with limits. In many countries, copyright for purely AI-generated code is uncertain or not available. That affects your ability to stop others copying it. I cannot resolve this and will not pretend to.
- Upstream author credit and licence text stay with anything derived.

## 6.2 Third-party components (recorded at selection, verified at implementation)

| Component | Licence | Source | Status |
|---|---|---|---|
| Kotlin, Jetpack, Compose, Room, WorkManager | Apache-2.0 | Google and JetBrains | Verify the files at Phase 1 |
| Gradle, AGP | Apache-2.0 | | Verify |
| Plus Jakarta Sans | OFL-1.1 | Fontsource, google/fonts | Licence text attached in the repo (licences/) |
| IBM Plex Sans Arabic | OFL-1.1 (Reserved Font Name "Plex") | Fontsource, google/fonts | Licence text attached in the repo (licences/). Must not be modified and still called Plex |
| Poppins, Cairo, Tajawal, Readex Pro | OFL-1.1 | Fontsource | Test only, licence texts attached |
| Metropolis | Unlicense (public domain) | github.com/dw5/Metropolis | Verified from the repo's licence file, text attached |
OFL fonts: bundling is allowed, selling the font alone is not, and a modified font may not keep the Reserved Font Name. The lab therefore uses unmodified font files and per-script styling and does not merge fonts.

## 6.3 AI-generated code limitations
- AI-written code may resemble public code and may contain mistakes. Every financial rule is protected by tests, and every dependency is recorded here.
- Prompts and outputs may be seen by the AI service providers' systems. No private financial data is given to the builder for development; test data is invented.

## 6.4 Old app baseline record
- Version 1.10.2.1 "Ledger Check", build 46.
- Source commit 49c41eeb32bb66dd22a8d3a7a4eaafc90204be41 (2026-12-01 22:26:14 +02:00).
- APK asset app-release.apk, 31,385,857 bytes, SHA-256 45e73c89f85bb9ee13c2b30cf356c095ba3ea53a97dade620a8df008e59d2ad1. GitHub's own digest for the asset matches my download.
- Built by GitHub Actions run 46737762822 on that commit (success). The release tag `personal-build` is movable and now points at a different commit, so the commit-to-APK link rests on the build run, not the tag.
- Signing certificate SHA-256: b72cc76e08a9ba298bfa483af50b04c109a8fdcb5003b3da352421235cd55566. I extracted the certificate from the APK's signing block and hashed it myself, and it equals the value pinned in the old repo's build workflow. The old app's private key is held outside the repo (CI secret); Koshari gets a different key (section 3.6).
- **Decision (Telegram 46575898): Expensy is NOT frozen, stopped or changed for Koshari. The two projects stay separate and Expensy keeps developing. The record below is simply the baseline Koshari's behaviour inventory was read from. Freezing is no longer a condition for anything.**
- (Superseded) Not frozen yet. The emulator run passed. Your own Galaxy A55 checks on this exact build are still open. After you confirm them, the freeze is: an immutable tag on 49c41ee, a copy of the APK, and these hashes.
- Known issue carried into the freeze: the background auto-pay worker and the foreground app can open the database at once ("database is locked"); it retries and the run passes.
