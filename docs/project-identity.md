# Project identity

The canonical public identity of the project. `README.md`, the GitHub About field and any package
metadata read their wording from this file. `ci/about-check.sh` compares the live About against it and
reports drift.

Changing a value here is a public-facing change: it goes through the same PR, CI and review gate as
code.

name: Koshari
description: Koshari — An offline-first, EGP-focused personal finance app for Android.
owner: Mohamed Ashraf
owner_url: https://github.com/iammohammedashraf
copyright: Copyright © 2026 Mohamed Ashraf.
licence: GPL-3.0-only (GNU General Public License version 3 only). See LICENSE.
platform: Android
package: com.instinctappsv8.koshari
topics:
  - android
  - kotlin
  - jetpack-compose
  - personal-finance
  - offline-first
  - room
  - egp
  - egypt
  - arabic

## Deliberately not claimed

- `apache-2.0`: withdrawn. The project is copyleft, not permissive.
- `released`, `stable`, `production-ready`: the app is pre-1.0 with debug builds only.
- Any trademark registration. The licence, whenever it lands, will not grant rights to the Koshari name
  or logo, and nothing here implies endorsement.

## Why the description is one line

GitHub shows the description in search results, link previews and the repository header. A single
canonical sentence, stored once and mirrored, is the only way the About field and the README cannot
quietly disagree.
